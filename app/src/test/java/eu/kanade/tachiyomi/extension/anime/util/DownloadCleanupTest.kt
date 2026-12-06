package eu.kanade.tachiyomi.extension.anime.util

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class DownloadCleanupTest {

    @Test
    fun `an install still in flight keeps the download row`() {
        shouldRemoveDownloadRow(installing = true, keepForRetry = false) shouldBe false
    }

    @Test
    fun `a download kept for retry keeps the download row`() {
        shouldRemoveDownloadRow(installing = false, keepForRetry = true) shouldBe false
    }

    @Test
    fun `a finished download removes the download row`() {
        shouldRemoveDownloadRow(installing = false, keepForRetry = false) shouldBe true
    }
}
