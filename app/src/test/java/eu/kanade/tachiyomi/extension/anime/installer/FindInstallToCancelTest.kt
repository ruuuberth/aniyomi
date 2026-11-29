package eu.kanade.tachiyomi.extension.anime.installer

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class FindInstallToCancelTest {

    @Test
    fun `an unknown id never cancels another active install`() {
        val active = 10L
        val requested = 20L

        findInstallToCancel(
            queue = emptyList(),
            waitingInstall = active,
            downloadId = requested,
            entryId = { it },
        ) shouldBe null
    }

    @Test
    fun `the matching active install is selected`() {
        findInstallToCancel(
            queue = emptyList(),
            waitingInstall = 20L,
            downloadId = 20L,
            entryId = { it },
        ) shouldBe 20L
    }

    @Test
    fun `a queued install is selected before the active one`() {
        findInstallToCancel(
            queue = listOf(20L),
            waitingInstall = 10L,
            downloadId = 20L,
            entryId = { it },
        ) shouldBe 20L
    }
}
