package eu.kanade.tachiyomi.ui.player.utils

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tachiyomi.domain.track.anime.model.AnimeTrack

class AniSkipMalIdResolverTest {

    private companion object {
        const val MYANIMELIST = 1L
        const val ANILIST = 2L
        const val KITSU = 3L
        const val SHIKIMORI = 4L
    }

    private fun track(trackerId: Long, remoteId: Long) = AnimeTrack(
        id = 1L,
        animeId = 1L,
        trackerId = trackerId,
        remoteId = remoteId,
        libraryId = null,
        title = "Anime",
        lastEpisodeSeen = 0.0,
        totalEpisodes = 12L,
        status = 1L,
        score = 0.0,
        remoteUrl = "",
        startDate = 0L,
        finishDate = 0L,
        private = false,
    )

    private val resolvedAniList = mutableListOf<Long>()
    private val resolver = AniSkipMalIdResolver(
        resolveAniList = { id ->
            resolvedAniList += id
            0L
        },
    )

    @Test
    fun `myanimelist track after an ignored tracker is used`() {
        val malId = resolver.resolve(
            tracks = listOf(track(KITSU, 0L), track(MYANIMELIST, 42L)),
        )

        malId shouldBe 42L
    }

    @Test
    fun `anilist remote id resolved through graphql is used`() {
        val resolving = AniSkipMalIdResolver(resolveAniList = { it + 10L })

        val malId = resolving.resolve(tracks = listOf(track(ANILIST, 7L)))

        malId shouldBe 17L
    }

    @Test
    fun `a failing anilist resolution falls through to a later track`() {
        val malId = resolver.resolve(
            tracks = listOf(
                track(ANILIST, 3L),
                track(MYANIMELIST, 99L),
            ),
        )

        malId shouldBe 99L
        resolvedAniList shouldBe listOf(3L)
    }

    @Test
    fun `trackers without mal id are ignored`() {
        val malId = resolver.resolve(
            tracks = listOf(track(KITSU, 55L), track(SHIKIMORI, 56L)),
        )

        malId shouldBe null
        resolvedAniList shouldBe emptyList()
    }

    @Test
    fun `no tracks yields no mal id`() {
        val malId = resolver.resolve(tracks = emptyList())

        malId shouldBe null
    }

    @Test
    fun `a zero mal id is not a resolution`() {
        val malId = resolver.resolve(tracks = listOf(track(ANILIST, 3L)))

        malId shouldBe null
        resolvedAniList shouldBe listOf(3L)
    }

    @Test
    fun `the first track yielding a mal id wins`() {
        val malId = resolver.resolve(
            tracks = listOf(
                track(MYANIMELIST, 11L),
                track(MYANIMELIST, 22L),
            ),
        )

        malId shouldBe 11L
    }
}
