package eu.kanade.tachiyomi.extension.anime.installer

import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.ContextCompat
import eu.kanade.tachiyomi.extension.InstallStep
import eu.kanade.tachiyomi.util.lang.use
import eu.kanade.tachiyomi.util.system.getParcelableExtraCompat
import eu.kanade.tachiyomi.util.system.getUriSize
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import logcat.LogPriority
import tachiyomi.core.common.util.lang.withUIContext
import tachiyomi.core.common.util.system.logcat
import java.util.concurrent.atomic.AtomicInteger

class PackageInstallerInstallerAnime(private val service: Service) : InstallerAnime(service) {

    private val packageInstaller = service.packageManager.packageInstaller

    private val installScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val copiesInProgress = AtomicInteger(0)

    private val packageActionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    val userAction = intent.getParcelableExtraCompat<Intent>(Intent.EXTRA_INTENT)
                    if (userAction == null) {
                        logcat(LogPriority.ERROR) { "Fatal error for $intent" }
                        activeSession.abandon()
                        continueQueue(InstallStep.Error)
                        return
                    }
                    userAction.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    service.startActivity(userAction)
                }
                PackageInstaller.STATUS_FAILURE_ABORTED -> {
                    activeSession.abandon()
                    continueQueue(InstallStep.Idle)
                }
                PackageInstaller.STATUS_SUCCESS -> {
                    activeSession.complete()
                    continueQueue(InstallStep.Installed)
                }
                else -> {
                    activeSession.abandon()
                    continueQueue(InstallStep.Error)
                }
            }
        }
    }

    private val activeSession = ActivePackageInstallerSession<Entry>(
        abandonSession = packageInstaller::abandonSession,
        onCleanupError = { error ->
            logcat(LogPriority.WARN, error) { "Could not abandon the extension install session" }
        },
    )

    // Always ready
    override var ready = true

    override fun processEntry(entry: Entry) {
        super.processEntry(entry)
        activeSession.complete()

        val sessionId = try {
            val installParams = PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                installParams.setRequireUserAction(
                    PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED,
                )
            }
            packageInstaller.createSession(installParams).also { activeSession.start(entry, it) }
        } catch (e: Exception) {
            failInstall(entry, e)
            return
        }

        copiesInProgress.incrementAndGet()
        installScope.launch {
            try {
                val fileSize = service.getUriSize(entry.uri) ?: throw IllegalStateException()
                val inputStream = service.contentResolver.openInputStream(entry.uri) ?: throw IllegalStateException()
                val session = packageInstaller.openSession(sessionId)
                val outputStream = session.openWrite(entry.downloadId.toString(), 0, fileSize)
                session.use {
                    arrayOf(inputStream, outputStream).use {
                        inputStream.copyTo(outputStream)
                        session.fsync(outputStream)
                    }

                    val intentSender = PendingIntent.getBroadcast(
                        service,
                        sessionId,
                        Intent(INSTALL_ACTION).setPackage(service.packageName),
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0,
                    ).intentSender
                    session.commit(intentSender)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withUIContext {
                    failInstall(entry, e)
                }
            } finally {
                copiesInProgress.decrementAndGet()
            }
        }
    }

    private fun failInstall(entry: Entry, error: Exception) {
        logcat(LogPriority.ERROR, error) { "Failed to install extension ${entry.downloadId} ${entry.uri}" }
        activeSession.abandon()
        continueQueue(InstallStep.Error)
    }

    override fun cancelEntry(entry: Entry): Boolean {
        if (copiesInProgress.get() > 0 && activeSession.value?.first == entry) {
            return false
        }
        activeSession.value?.let { (activeEntry, _) ->
            if (activeEntry == entry) {
                activeSession.abandon()
                // Abandoning the session means PackageInstaller will not send a result for it.
                // Remove the entry from the queue now instead of leaving the service waiting.
                return true
            }
        }
        return true
    }

    override fun onDestroy() {
        installScope.cancel()
        activeSession.abandon()
        service.unregisterReceiver(packageActionReceiver)
        super.onDestroy()
    }

    init {
        ContextCompat.registerReceiver(
            service,
            packageActionReceiver,
            IntentFilter(INSTALL_ACTION),
            ContextCompat.RECEIVER_EXPORTED,
        )
    }
}

private const val INSTALL_ACTION = "PackageInstallerInstaller.INSTALL_ACTION"
