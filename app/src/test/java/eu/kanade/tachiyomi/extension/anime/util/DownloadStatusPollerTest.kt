package eu.kanade.tachiyomi.extension.anime.util

import android.app.DownloadManager
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.seconds

class DownloadStatusPollerTest {

    @Test
    fun `queries every tracked download in a single request`() = runTest {
        val queries = mutableListOf<List<Long>>()
        val poller = DownloadStatusPoller(
            queryStatuses = { ids ->
                queries += ids.toList()
                ids.associateWith { DownloadManager.STATUS_RUNNING }
            },
            onStatus = { _, _ -> DownloadStatusPoller.Outcome.Continue },
        )

        poller.start(this, 1)
        poller.start(this, 2)
        runCurrent()

        queries shouldBe listOf(listOf(1L, 2L))

        advanceTimeBy(1.seconds)
        runCurrent()

        queries shouldBe listOf(listOf(1L, 2L), listOf(1L, 2L))

        poller.stop(1)
        poller.stop(2)
        advanceUntilIdle()
    }

    @Test
    fun `an id reported as finished stops being polled`() = runTest {
        val queries = mutableListOf<List<Long>>()
        val poller = DownloadStatusPoller(
            queryStatuses = { ids ->
                queries += ids.toList()
                ids.associateWith {
                    if (it == 2L) DownloadManager.STATUS_SUCCESSFUL else DownloadManager.STATUS_RUNNING
                }
            },
            onStatus = { _, status ->
                if (status == DownloadManager.STATUS_SUCCESSFUL) {
                    DownloadStatusPoller.Outcome.Finished
                } else {
                    DownloadStatusPoller.Outcome.Continue
                }
            },
        )

        poller.start(this, 1)
        poller.start(this, 2)
        runCurrent()

        advanceTimeBy(1.seconds)
        runCurrent()

        queries shouldBe listOf(listOf(1L, 2L), listOf(1L))

        poller.stop(1)
        advanceUntilIdle()
    }

    @Test
    fun `a download missing from the query is reported once and dropped`() = runTest {
        val queries = mutableListOf<List<Long>>()
        val reports = mutableListOf<Pair<Long, Int>>()
        val poller = DownloadStatusPoller(
            queryStatuses = { ids ->
                queries += ids.toList()
                emptyMap()
            },
            onStatus = { id, status ->
                reports += id to status
                DownloadStatusPoller.Outcome.Finished
            },
        )

        poller.start(this, 42)
        advanceUntilIdle()

        reports shouldBe listOf(42L to DownloadStatusPoller.DOWNLOAD_MISSING)
        queries shouldBe listOf(listOf(42L))
    }

    @Test
    fun `a failing query is retried on the next interval`() = runTest {
        var calls = 0
        val reports = mutableListOf<Int>()
        val poller = DownloadStatusPoller(
            queryStatuses = {
                calls++
                if (calls == 1) error("query failed")
                mapOf(1L to DownloadManager.STATUS_RUNNING)
            },
            onStatus = { _, status ->
                reports += status
                DownloadStatusPoller.Outcome.Continue
            },
        )

        poller.start(this, 1)
        advanceTimeBy(1.seconds)
        runCurrent()

        calls shouldBe 2
        reports shouldBe listOf(DownloadManager.STATUS_RUNNING)

        poller.stop(1)
        advanceUntilIdle()
    }

    @Test
    fun `a stopped download is no longer reported`() = runTest {
        val reports = mutableListOf<Long>()
        val poller = DownloadStatusPoller(
            queryStatuses = { ids -> ids.associateWith { DownloadManager.STATUS_RUNNING } },
            onStatus = { id, _ ->
                reports += id
                DownloadStatusPoller.Outcome.Continue
            },
        )

        poller.start(this, 7)
        runCurrent()
        poller.stop(7)

        advanceTimeBy(1.seconds)
        runCurrent()

        reports shouldBe listOf(7L)
        advanceUntilIdle()
    }

    @Test
    fun `tracking a new download after the loop drains starts polling again`() = runTest {
        val queries = mutableListOf<List<Long>>()
        val poller = DownloadStatusPoller(
            queryStatuses = { ids ->
                queries += ids.toList()
                ids.associateWith { DownloadManager.STATUS_RUNNING }
            },
            onStatus = { _, _ -> DownloadStatusPoller.Outcome.Continue },
        )

        poller.start(this, 1)
        runCurrent()
        poller.stop(1)
        advanceUntilIdle()

        poller.start(this, 2)
        runCurrent()

        queries shouldBe listOf(listOf(1L), listOf(2L))

        poller.stop(2)
        advanceUntilIdle()
    }

    @Test
    fun `starting the same download twice tracks it once`() = runTest {
        val queries = mutableListOf<List<Long>>()
        val reports = mutableListOf<Long>()
        val poller = DownloadStatusPoller(
            queryStatuses = { ids ->
                queries += ids.toList()
                ids.associateWith { DownloadManager.STATUS_RUNNING }
            },
            onStatus = { id, _ ->
                reports += id
                DownloadStatusPoller.Outcome.Continue
            },
        )

        poller.start(this, 5)
        poller.start(this, 5)
        runCurrent()

        queries shouldBe listOf(listOf(5L))
        reports shouldBe listOf(5L)

        poller.stop(5)
        advanceUntilIdle()
    }

    @Test
    fun `a failing query is reported before being retried`() = runTest {
        val errors = mutableListOf<String>()
        val poller = DownloadStatusPoller(
            queryStatuses = { error("query failed") },
            onStatus = { _, _ -> DownloadStatusPoller.Outcome.Continue },
            onError = { errors += it.message.orEmpty() },
        )

        poller.start(this, 1)
        runCurrent()

        errors shouldBe listOf("query failed")

        poller.stop(1)
        advanceUntilIdle()
    }

    @Test
    fun `stopping the last download releases the loop immediately`() = runTest {
        val queries = mutableListOf<List<Long>>()
        val poller = DownloadStatusPoller(
            queryStatuses = { ids ->
                queries += ids.toList()
                ids.associateWith { DownloadManager.STATUS_RUNNING }
            },
            onStatus = { _, _ -> DownloadStatusPoller.Outcome.Continue },
        )

        poller.start(this, 1)
        runCurrent()

        poller.stop(1)
        poller.start(this, 2)
        runCurrent()

        queries shouldBe listOf(listOf(1L), listOf(2L))

        poller.stop(2)
        advanceUntilIdle()
    }

    @Test
    fun `consecutive query failures are reported once per streak`() = runTest {
        var calls = 0
        val errors = mutableListOf<String>()
        val poller = DownloadStatusPoller(
            queryStatuses = {
                calls++
                if (calls == 3) {
                    mapOf(1L to DownloadManager.STATUS_RUNNING)
                } else {
                    error("query failed")
                }
            },
            onStatus = { _, _ -> DownloadStatusPoller.Outcome.Continue },
            onError = { errors += it.message.orEmpty() },
        )

        poller.start(this, 1)
        runCurrent()
        advanceTimeBy(1.seconds)
        runCurrent()
        advanceTimeBy(1.seconds)
        runCurrent()
        advanceTimeBy(1.seconds)
        runCurrent()

        calls shouldBe 4
        errors shouldBe listOf("query failed", "query failed")

        poller.stop(1)
        advanceUntilIdle()
    }
}
