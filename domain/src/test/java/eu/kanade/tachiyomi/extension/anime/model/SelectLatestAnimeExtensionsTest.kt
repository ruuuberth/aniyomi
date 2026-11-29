package eu.kanade.tachiyomi.extension.anime.model

import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import mihon.domain.extension.anime.model.AnimeExtensionStore
import org.junit.jupiter.api.Test

class SelectLatestAnimeExtensionsTest {

    @Test
    fun `newer package wins regardless of store order`() {
        val legacy = available(versionCode = 32, isLegacy = true)
        val canonical = available(versionCode = 33, isLegacy = false)

        listOf(legacy, canonical).selectLatestAnimeExtensions().single().versionCode shouldBe 33
        listOf(canonical, legacy).selectLatestAnimeExtensions().single().versionCode shouldBe 33
    }

    @Test
    fun `canonical store wins when versions are equal`() {
        val legacy = available(versionCode = 33, isLegacy = true)
        val canonical = available(versionCode = 33, isLegacy = false)

        listOf(legacy, canonical).selectLatestAnimeExtensions().single().store.isLegacy shouldBe false
        listOf(canonical, legacy).selectLatestAnimeExtensions().single().store.isLegacy shouldBe false
    }

    @Test
    fun `different packages are all preserved`() {
        val first = available(pkgName = "first", versionCode = 1)
        val second = available(pkgName = "second", versionCode = 2)

        listOf(first, second).selectLatestAnimeExtensions() shouldHaveSize 2
    }

    private fun available(
        pkgName: String = "eu.kanade.tachiyomi.animeextension.es.animeytes",
        versionCode: Long,
        isLegacy: Boolean = false,
    ): AnimeExtension.Available {
        val store = AnimeExtensionStore(
            indexUrl = if (isLegacy) "https://example.com/repo.json" else "https://example.com/index.pb",
            name = "Test",
            badgeLabel = "Test",
            signingKey = "key",
            contact = AnimeExtensionStore.Contact("https://example.com", null),
            isLegacy = isLegacy,
            extensionListUrl = null,
        )

        return AnimeExtension.Available(
            name = "AnimeYT.es",
            pkgName = pkgName,
            versionName = versionCode.toString(),
            versionCode = versionCode,
            libVersion = 16.0,
            lang = "es",
            isNsfw = false,
            isTorrent = false,
            sources = emptyList(),
            apkUrl = "https://example.com/$versionCode.apk",
            iconUrl = "https://example.com/icon.png",
            store = store,
        )
    }
}
