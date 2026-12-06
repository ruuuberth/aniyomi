package eu.kanade.tachiyomi.extension.anime.util

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.Cursor
import android.net.Uri
import android.os.Environment
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.net.toUri
import eu.kanade.domain.base.BasePreferences
import eu.kanade.tachiyomi.extension.InstallStep
import eu.kanade.tachiyomi.extension.anime.AnimeExtensionManager
import eu.kanade.tachiyomi.extension.anime.installer.InstallerAnime
import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension
import eu.kanade.tachiyomi.util.storage.getUriCompat
import eu.kanade.tachiyomi.util.system.isPackageInstalled
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.logcat
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import kotlin.time.Duration.Companion.seconds

/**
 * The installer which installs, updates and uninstalls the extensions.
 *
 * @param context The application context.
 */
internal class AnimeExtensionInstaller(private val context: Context) {

    /**
     * The system's download manager
     */
    private val downloadManager = context.getSystemService<DownloadManager>()!!

    private val installScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * The broadcast receiver which listens to download completion events.
     */
    private val downloadReceiver = DownloadCompletionReceiver()

    /**
     * All mutable download state is protected by this lock. Downloads are started from IO
     * coroutines while broadcasts arrive on the main thread, so a plain HashMap is not enough.
     */
    private val downloadLock = Any()

    /**
     * The currently requested downloads, with the package name (unique id) as key, and the id
     * returned by the download manager.
     */
    private val activeDownloads = mutableMapOf<String, Long>()

    private val downloadsStateFlows = mutableMapOf<Long, MutableStateFlow<InstallStep>>()

    /**
     * Downloads handed to an installer. A download can be found again by [recoverDownloads]
     * while its broadcast is delayed, so this prevents starting the same APK twice.
     */
    private val installsInProgress = mutableSetOf<Long>()

    /**
     * Downloads rediscovered after process death. They no longer have a StateFlow, but their
     * completion must still be accepted and installed.
     */
    private val recoveredDownloads = mutableSetOf<Long>()

    /**
     * Downloads whose foreground service could not be started. Their DownloadManager row is
     * kept so the installation can be retried the next time the app is in the foreground.
     */
    private val downloadsToRetry = mutableSetOf<Long>()

    private val extensionInstaller = Injekt.get<BasePreferences>().extensionInstaller()

    private val downloadDir: File
        get() = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)
            ?: File(context.filesDir, Environment.DIRECTORY_DOWNLOADS)

    /**
     * Adds the given extension to the downloads queue and returns an observable containing its
     * step in the installation process.
     *
     * @param url The url of the apk.
     * @param extension The extension to install.
     */
    fun downloadAndInstall(url: String, extension: AnimeExtension): Flow<InstallStep> {
        val pkgName = extension.pkgName
        val downloadUri = url.toUri()
        val request = DownloadManager.Request(downloadUri)
            .setTitle(extension.name)
            .setMimeType(APK_MIME)
            .setDestinationInExternalFilesDir(
                context,
                Environment.DIRECTORY_DOWNLOADS,
                downloadUri.lastPathSegment,
            )
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)

        val downloadStateFlow = MutableStateFlow(InstallStep.Pending)
        var previousId: Long? = null
        var previousStateFlow: MutableStateFlow<InstallStep>? = null

        val id = try {
            synchronized(downloadLock) {
                previousId = activeDownloads[pkgName]
                previousStateFlow = previousId?.let { downloadsStateFlows[it] }

                // A new request for the same package supersedes the old one. Remove the old
                // mapping before enqueueing so a late completion cannot be mistaken for the new
                // download, and cleanup of the old flow can only target its own id.
                previousId?.let { deleteDownloadLocked(it) }

                downloadManager.enqueue(request).also { newId ->
                    activeDownloads[pkgName] = newId
                    downloadsStateFlows[newId] = downloadStateFlow
                    downloadReceiver.register()
                }
            }
        } finally {
            // The previous flow must always reach a terminal state, including when enqueueing
            // the replacement fails.
            previousStateFlow?.value = InstallStep.Idle
            previousId?.let { InstallerAnime.cancelInstallQueue(context, it) }

            val keepReceiver = synchronized(downloadLock) {
                activeDownloads.isNotEmpty() || recoveredDownloads.isNotEmpty()
            }
            if (!keepReceiver) {
                downloadReceiver.unregister()
            }
        }

        // Poll download status as a fallback for a lost or early DOWNLOAD_COMPLETE broadcast.
        val pollStatusFlow = downloadStatusFlow(id).mapNotNull { downloadStatus ->
            when (downloadStatus) {
                DownloadManager.STATUS_PENDING -> InstallStep.Pending
                DownloadManager.STATUS_RUNNING -> InstallStep.Downloading
                DownloadManager.STATUS_SUCCESSFUL -> {
                    onDownloadComplete(id)
                    InstallStep.Installing
                }
                DownloadManager.STATUS_FAILED -> {
                    updateInstallStep(id, InstallStep.Error)
                    InstallStep.Error
                }
                DOWNLOAD_MISSING -> {
                    updateInstallStep(id, InstallStep.Error)
                    InstallStep.Error
                }
                else -> null
            }
        }

        return merge(downloadStateFlow, pollStatusFlow).transformWhile {
            emit(it)
            // Stop when the application is installed or errors
            !it.isCompleted()
        }.onCompletion {
            // Always notify on main thread
            withUIContext {
                deleteDownload(id, preserveForRetry = true)
            }
        }
    }

    /**
     * Returns a flow that polls the given download id for its status every second, as the
     * manager doesn't have any notification system. It'll stop once the download finishes.
     *
     * @param id The id of the download to poll.
     */
    private fun downloadStatusFlow(id: Long): Flow<Int> = flow {
        val query = DownloadManager.Query().setFilterById(id)

        while (true) {
            val downloadStatus = downloadManager.query(query).use { cursor ->
                if (!cursor.moveToFirst()) return@use DOWNLOAD_MISSING
                cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
            }

            emit(downloadStatus)

            // Stop polling when the download fails or finishes
            if (downloadStatus == DownloadManager.STATUS_SUCCESSFUL ||
                downloadStatus == DownloadManager.STATUS_FAILED ||
                downloadStatus == DOWNLOAD_MISSING
            ) {
                return@flow
            }

            delay(1.seconds)
        }
    }
        // Ignore duplicate results
        .distinctUntilChanged()

    /**
     * Starts an intent to install the extension at the given uri.
     *
     * @param uri The uri of the extension to install.
     */
    fun installApk(downloadId: Long, uri: Uri) {
        synchronized(downloadLock) {
            if (!installsInProgress.add(downloadId)) return
            // A retry has been started; a new failure will add it again.
            downloadsToRetry.remove(downloadId)
        }

        installScope.launch {
            try {
                when (val installer = extensionInstaller.get()) {
                    BasePreferences.ExtensionInstaller.LEGACY -> {
                        val intent = Intent(context, AnimeExtensionInstallActivity::class.java)
                            .setDataAndType(uri, APK_MIME)
                            .putExtra(EXTRA_DOWNLOAD_ID, downloadId)
                            .setFlags(
                                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION,
                            )

                        context.startActivity(intent)
                    }
                    BasePreferences.ExtensionInstaller.PRIVATE -> {
                        val extensionManager = Injekt.get<AnimeExtensionManager>()
                        val tempFile = File(context.cacheDir, "temp_$downloadId")

                        if (tempFile.exists() && !tempFile.delete()) {
                            // Unlikely but just in case
                            extensionManager.updateInstallStep(downloadId, InstallStep.Error)
                            return@launch
                        }

                        try {
                            context.contentResolver.openInputStream(uri)?.use { input ->
                                tempFile.outputStream().use { output ->
                                    input.copyTo(output)
                                }
                            }

                            if (AnimeExtensionLoader.installPrivateExtensionFile(context, tempFile)) {
                                extensionManager.updateInstallStep(downloadId, InstallStep.Installed)
                            } else {
                                extensionManager.updateInstallStep(downloadId, InstallStep.Error)
                            }
                        } catch (e: Exception) {
                            logcat(LogPriority.ERROR, e) { "Failed to read downloaded extension file." }
                            extensionManager.updateInstallStep(downloadId, InstallStep.Error)
                        }

                        tempFile.delete()
                    }
                    else -> {
                        val intent =
                            AnimeExtensionInstallService.getIntent(context, downloadId, uri, installer)
                        ContextCompat.startForegroundService(context, intent)
                    }
                }
            } catch (e: Exception) {
                // Android 12+ can reject a foreground service started from a background download
                // broadcast. Keep the completed download and fail this attempt cleanly instead of
                // crashing the app; recoverDownloads() will retry when the app is visible again.
                logcat(LogPriority.ERROR, e) { "Failed to start extension installer for $downloadId" }
                synchronized(downloadLock) { downloadsToRetry.add(downloadId) }
                updateInstallStep(downloadId, InstallStep.Error)
            }
        }
    }

    /**
     * Handles a completed download and starts its installation.
     */
    fun onDownloadComplete(downloadId: Long) {
        if (!isTracked(downloadId)) return

        val download = queryDownload(downloadId) ?: run {
            updateInstallStep(downloadId, InstallStep.Error)
            return
        }

        when (download.status) {
            DownloadManager.STATUS_SUCCESSFUL -> {
                val uri = download.uri
                if (uri == null) {
                    logcat(LogPriority.ERROR) { "Couldn't locate downloaded APK for $downloadId" }
                    updateInstallStep(downloadId, InstallStep.Error)
                } else {
                    installApk(downloadId, uri)
                }
            }
            DownloadManager.STATUS_FAILED -> updateInstallStep(downloadId, InstallStep.Error)
            else -> Unit
        }
    }

    /**
     * Installs downloads that completed while the process was dead or while their completion
     * broadcast was missed. Only files downloaded by the extension installer are considered.
     */
    fun recoverDownloads() {
        val downloads = mutableListOf<Pair<Long, DownloadInfo>>()
        var hasRunningDownload = false

        downloadManager.query(DownloadManager.Query()).use { cursor ->
            while (cursor.moveToNext()) {
                val info = readDownloadInfo(cursor)
                val id = cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_ID))
                val isRunning = info.status == DownloadManager.STATUS_PENDING ||
                    info.status == DownloadManager.STATUS_RUNNING
                val isFinished = info.status == DownloadManager.STATUS_SUCCESSFUL ||
                    info.status == DownloadManager.STATUS_FAILED

                if (isRunning) {
                    // The process died while downloading: re-register the completion receiver
                    // and remember this id, since it has no in-memory StateFlow anymore.
                    synchronized(downloadLock) { recoveredDownloads.add(id) }
                    hasRunningDownload = true
                } else if (info.belongsToExtensionDownloads && isFinished) {
                    downloads += id to info
                }
            }
        }

        if (hasRunningDownload) {
            downloadReceiver.register()
        }

        downloads.forEach { (id, download) ->
            when (download.status) {
                DownloadManager.STATUS_SUCCESSFUL -> download.uri?.let { installApk(id, it) }
                DownloadManager.STATUS_FAILED -> {
                    if (!isTracked(id)) downloadManager.remove(id)
                }
            }
        }
    }

    /**
     * Cancels extension install and remove from download manager and installer.
     */
    fun cancelInstall(pkgName: String) {
        val cancelled = synchronized(downloadLock) {
            activeDownloads.remove(pkgName)?.let { downloadId ->
                downloadsToRetry.remove(downloadId)
                installsInProgress.remove(downloadId)
                recoveredDownloads.remove(downloadId)
                downloadId to downloadsStateFlows[downloadId]
            }
        } ?: return
        val (downloadId, stateFlow) = cancelled

        // Emit the terminal state before removing the DownloadManager row. The polling branch
        // can then never report a missing download as an error for a user cancellation.
        stateFlow?.value = InstallStep.Idle
        downloadManager.remove(downloadId)
        InstallerAnime.cancelInstallQueue(context, downloadId)
    }

    /**
     * Starts an intent to uninstall the extension by the given package name.
     *
     * @param pkgName The package name of the extension to uninstall
     */
    fun uninstallApk(pkgName: String) {
        if (context.isPackageInstalled(pkgName)) {
            @Suppress("DEPRECATION")
            val intent = Intent(Intent.ACTION_UNINSTALL_PACKAGE, "package:$pkgName".toUri())
                .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        } else {
            AnimeExtensionLoader.uninstallPrivateExtension(context, pkgName)
            AnimeExtensionInstallReceiver.notifyRemoved(context, pkgName)
        }
    }

    /**
     * Sets the step of the installation of an extension.
     *
     * @param downloadId The id of the download.
     * @param step New install step.
     */
    fun updateInstallStep(downloadId: Long, step: InstallStep) {
        val stateFlow: MutableStateFlow<InstallStep>?
        var removeDownload = false
        var unregisterReceiver = false

        synchronized(downloadLock) {
            stateFlow = downloadsStateFlows[downloadId]
            val tracked = stateFlow != null ||
                downloadId in installsInProgress ||
                downloadId in recoveredDownloads ||
                downloadId in activeDownloads.values

            if (step.isCompleted()) {
                installsInProgress.remove(downloadId)
                recoveredDownloads.remove(downloadId)
                removeDownload = tracked && downloadId !in downloadsToRetry
                unregisterReceiver = activeDownloads.isEmpty() && recoveredDownloads.isEmpty()
            }
        }

        stateFlow?.value = step

        // A download recovered after process death has no StateFlow, so terminal steps must
        // still clean its DownloadManager row.
        if (removeDownload) {
            downloadManager.remove(downloadId)
        }
        if (unregisterReceiver) {
            downloadReceiver.unregister()
        }
    }

    /**
     * Removes the download with the given id. The package mapping is only removed when it still
     * points to this id, so a late cleanup can never delete a newer download for the package.
     */
    private fun deleteDownload(downloadId: Long, preserveForRetry: Boolean = false) {
        val unregister: Boolean
        val keepForRetry: Boolean
        val installing: Boolean

        synchronized(downloadLock) {
            installing = downloadId in installsInProgress
            downloadsStateFlows.remove(downloadId)
            recoveredDownloads.remove(downloadId)

            activeDownloads.entries
                .firstOrNull { it.value == downloadId }
                ?.let { activeDownloads.remove(it.key) }

            keepForRetry = preserveForRetry && downloadId in downloadsToRetry
            if (!keepForRetry) {
                downloadsToRetry.remove(downloadId)
            }
            unregister = activeDownloads.isEmpty() && recoveredDownloads.isEmpty()
        }

        if (shouldRemoveDownloadRow(installing, keepForRetry)) {
            downloadManager.remove(downloadId)
        }
        if (unregister) {
            downloadReceiver.unregister()
        }
    }

    /**
     * Removes all in-memory state for the given download. Caller must hold [downloadLock].
     */
    private fun deleteDownloadLocked(downloadId: Long) {
        downloadsStateFlows.remove(downloadId)
        installsInProgress.remove(downloadId)
        recoveredDownloads.remove(downloadId)
        downloadsToRetry.remove(downloadId)
        activeDownloads.entries
            .firstOrNull { it.value == downloadId }
            ?.let { activeDownloads.remove(it.key) }
        downloadManager.remove(downloadId)
    }

    private fun isTracked(downloadId: Long): Boolean = synchronized(downloadLock) {
        downloadsStateFlows.containsKey(downloadId) ||
            downloadId in installsInProgress ||
            downloadId in recoveredDownloads ||
            downloadId in activeDownloads.values
    }

    private fun queryDownload(downloadId: Long): DownloadInfo? {
        val query = DownloadManager.Query().setFilterById(downloadId)
        return downloadManager.query(query).use { cursor ->
            if (!cursor.moveToFirst()) return null
            readDownloadInfo(cursor)
        }
    }

    private fun readDownloadInfo(cursor: Cursor): DownloadInfo {
        val status = cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
        val localUri = cursor.getString(
            cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI),
        )?.toUri()

        val file = localUri
            ?.takeIf { it.scheme == "file" }
            ?.path
            ?.let(::File)
        val belongsToExtensionDownloads = file != null && isExtensionDownload(file)

        val uri = when {
            status != DownloadManager.STATUS_SUCCESSFUL -> null
            belongsToExtensionDownloads -> file!!.getUriCompat(context)
            localUri?.scheme == "content" -> localUri
            else -> null
        }

        return DownloadInfo(status, uri, belongsToExtensionDownloads)
    }

    private fun isExtensionDownload(file: File): Boolean {
        return try {
            file.canonicalFile.toPath().startsWith(downloadDir.canonicalFile.toPath())
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Receiver that listens to download status events.
     */
    private inner class DownloadCompletionReceiver : BroadcastReceiver() {

        /**
         * Whether this receiver is currently registered.
         */
        private var isRegistered = false

        /**
         * Registers this receiver if it's not already.
         */
        fun register() {
            synchronized(downloadLock) {
                if (isRegistered) return
                isRegistered = true

                val filter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
                ContextCompat.registerReceiver(context, this, filter, ContextCompat.RECEIVER_EXPORTED)
            }
        }

        /**
         * Unregisters this receiver if it's not already.
         */
        fun unregister() {
            synchronized(downloadLock) {
                if (!isRegistered) return
                isRegistered = false

                context.unregisterReceiver(this)
            }
        }

        /**
         * Called when a download event is received. It looks for the download in the current active
         * downloads and notifies its installation step.
         */
        override fun onReceive(context: Context, intent: Intent?) {
            val id = intent?.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, 0) ?: return
            onDownloadComplete(id)
        }
    }

    private data class DownloadInfo(
        val status: Int,
        val uri: Uri?,
        val belongsToExtensionDownloads: Boolean,
    )

    companion object {
        const val APK_MIME = "application/vnd.android.package-archive"
        const val EXTRA_DOWNLOAD_ID = "AnimeExtensionInstaller.extra.DOWNLOAD_ID"
        private const val DOWNLOAD_MISSING = -1
    }
}

internal fun shouldRemoveDownloadRow(installing: Boolean, keepForRetry: Boolean): Boolean =
    !installing && !keepForRetry
