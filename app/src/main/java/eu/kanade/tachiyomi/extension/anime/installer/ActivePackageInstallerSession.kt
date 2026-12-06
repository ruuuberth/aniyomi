package eu.kanade.tachiyomi.extension.anime.installer

internal class ActivePackageInstallerSession<T>(
    private val abandonSession: (Int) -> Unit,
    private val onCleanupError: (SecurityException) -> Unit = {},
) {

    @get:Synchronized
    var value: Pair<T, Int>? = null
        private set

    @Synchronized
    fun start(entry: T, sessionId: Int) {
        value = entry to sessionId
    }

    @Synchronized
    fun complete() {
        value = null
    }

    @Synchronized
    fun abandon() {
        val session = value ?: return
        try {
            abandonSession(session.second)
        } catch (e: SecurityException) {
            onCleanupError(e)
        } finally {
            value = null
        }
    }
}
