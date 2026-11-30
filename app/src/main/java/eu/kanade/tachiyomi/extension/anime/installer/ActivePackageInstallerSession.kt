package eu.kanade.tachiyomi.extension.anime.installer

internal class ActivePackageInstallerSession<T>(
    private val abandonSession: (Int) -> Unit,
    private val onCleanupError: (SecurityException) -> Unit = {},
) {

    var value: Pair<T, Int>? = null
        private set

    fun start(entry: T, sessionId: Int) {
        value = entry to sessionId
    }

    fun complete() = Unit

    fun abandon() {
        val session = value ?: return
        try {
            abandonSession(session.second)
        } finally {
            value = null
        }
    }
}
