package eu.kanade.tachiyomi.extension.anime.util

import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.util.concurrent.atomic.AtomicInteger

class ExtensionUpdateBatchTest {

    @Test
    fun `never runs more updates than the configured limit`() = runTest {
        val batch = ExtensionUpdateBatch(maxConcurrent = 2)
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        val gate = CompletableDeferred<Unit>()

        batch.start(backgroundScope, (1..5).map { extension("ext$it") }) {
            maxActive.updateAndGet { maxOf(it, active.incrementAndGet()) }
            gate.await()
            active.decrementAndGet()
        }

        runCurrent()

        active.get() shouldBe 2
        maxActive.get() shouldBe 2

        gate.complete(Unit)
        advanceUntilIdle()

        maxActive.get() shouldBe 2
    }

    @Test
    fun `starting the batch twice does not duplicate work`() = runTest {
        val batch = ExtensionUpdateBatch(maxConcurrent = 1)
        val calls = AtomicInteger(0)
        val gate = CompletableDeferred<Unit>()
        val extensions = listOf(extension("a"), extension("b"))

        val first = batch.start(backgroundScope, extensions) {
            calls.incrementAndGet()
            gate.await()
        }
        val second = batch.start(backgroundScope, extensions) {
            calls.incrementAndGet()
            gate.await()
        }

        runCurrent()

        first shouldBe true
        second shouldBe false
        calls.get() shouldBe 1

        gate.complete(Unit)
        advanceUntilIdle()

        calls.get() shouldBe 2
        batch.isRunning shouldBe false
    }

    @Test
    fun `a failing update does not block the remaining ones`() = runTest {
        val batch = ExtensionUpdateBatch(maxConcurrent = 1)
        val completed = mutableListOf<String>()
        val extensions = listOf(extension("a"), extension("b"), extension("c"))

        batch.start(backgroundScope, extensions) { extension ->
            if (extension.pkgName == "b") error("boom")
            completed += extension.pkgName
        }

        advanceUntilIdle()

        completed shouldBe listOf("a", "c")
        batch.isRunning shouldBe false
    }

    @Test
    fun `reports the batch as running only while it runs`() = runTest {
        val batch = ExtensionUpdateBatch(maxConcurrent = 1)
        val states = mutableListOf<Boolean>()

        batch.start(
            scope = backgroundScope,
            extensions = listOf(extension("a")),
            onRunningChanged = { states += it },
        ) {}

        runCurrent()
        advanceUntilIdle()

        states shouldBe listOf(true, false)
    }

    private fun extension(pkgName: String) = AnimeExtension.Installed(
        name = pkgName,
        pkgName = pkgName,
        versionName = "1.0.0",
        versionCode = 1L,
        libVersion = 1.0,
        lang = "en",
        isNsfw = false,
        isTorrent = false,
        pkgFactory = null,
        sources = emptyList(),
        icon = null,
        hasUpdate = true,
        isShared = false,
    )
}
