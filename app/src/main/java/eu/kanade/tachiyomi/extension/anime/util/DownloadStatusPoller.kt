package eu.kanade.tachiyomi.extension.anime.util

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

internal class DownloadStatusPoller(
    private val queryStatuses: (LongArray) -> Map<Long, Int>,
    private val onStatus: (Long, Int) -> Outcome,
    private val onError: (Exception) -> Unit = {},
    private val pollInterval: Duration = 1.seconds,
) {

    enum class Outcome {
        Continue,
        Finished,
    }

    private val lock = Any()
    private val trackedIds = mutableSetOf<Long>()
    private var pollingJob: Job? = null

    fun start(scope: CoroutineScope, id: Long) {
        synchronized(lock) {
            trackedIds += id
            if (pollingJob?.isActive == true) return
            pollingJob = scope.launch { pollUntilDrained() }
        }
    }

    fun stop(id: Long) {
        synchronized(lock) {
            trackedIds -= id
            if (trackedIds.isEmpty()) {
                pollingJob?.cancel()
                pollingJob = null
            }
        }
    }

    private suspend fun pollUntilDrained() {
        var reportingQueryFailure = false
        try {
            while (true) {
                val ids = synchronized(lock) {
                    if (trackedIds.isEmpty()) {
                        pollingJob = null
                        return
                    }
                    trackedIds.toLongArray()
                }

                val statuses = try {
                    queryStatuses(ids)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!reportingQueryFailure) onError(e)
                    reportingQueryFailure = true
                    null
                }

                if (statuses != null) {
                    reportingQueryFailure = false
                    for (id in ids) {
                        if (synchronized(lock) { id !in trackedIds }) continue
                        val status = statuses[id] ?: DOWNLOAD_MISSING
                        if (onStatus(id, status) == Outcome.Finished) {
                            synchronized(lock) { trackedIds -= id }
                        }
                    }
                }

                delay(pollInterval)
            }
        } finally {
            synchronized(lock) {
                if (pollingJob === coroutineContext[Job]) {
                    pollingJob = null
                }
            }
        }
    }

    companion object {
        const val DOWNLOAD_MISSING = -1
    }
}
