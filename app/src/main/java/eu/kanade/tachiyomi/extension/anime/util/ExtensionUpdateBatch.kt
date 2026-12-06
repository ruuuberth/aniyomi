package eu.kanade.tachiyomi.extension.anime.util

import androidx.annotation.MainThread
import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.EmptyCoroutineContext

@MainThread
internal class ExtensionUpdateBatch(private val maxConcurrent: Int) {

    init {
        require(maxConcurrent > 0) { "maxConcurrent must be positive" }
    }

    private var runningJob: Job? = null

    val isRunning: Boolean
        get() = runningJob?.isActive == true

    fun start(
        scope: CoroutineScope,
        extensions: List<AnimeExtension.Installed>,
        onRunningChanged: (Boolean) -> Unit = {},
        onUpdateFailed: (AnimeExtension.Installed, Exception) -> Unit = { _, _ -> },
        update: suspend (AnimeExtension.Installed) -> Unit,
    ): Boolean {
        if (isRunning) return false
        if (extensions.isEmpty()) return false

        val job = finiteWorkScope(scope).launch {
            onRunningChanged(true)
            try {
                val semaphore = Semaphore(maxConcurrent)
                supervisorScope {
                    extensions.map { extension ->
                        launch {
                            semaphore.withPermit {
                                try {
                                    update(extension)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    onUpdateFailed(extension, e)
                                }
                            }
                        }
                    }.joinAll()
                }
            } finally {
                onRunningChanged(false)
            }
        }
        runningJob = job
        return true
    }

    private fun finiteWorkScope(scope: CoroutineScope): CoroutineScope {
        val parentJob = scope.coroutineContext[Job] ?: EmptyCoroutineContext
        val dispatcher = scope.coroutineContext[ContinuationInterceptor] ?: EmptyCoroutineContext
        val exceptionHandler = scope.coroutineContext[CoroutineExceptionHandler] ?: EmptyCoroutineContext
        return CoroutineScope(parentJob + dispatcher + exceptionHandler)
    }
}
