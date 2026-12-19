package eu.kanade.tachiyomi.ui.player.utils

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.track.anime.model.AnimeTrack

class AniSkipMalIdResolverTest {

    private companion object {
        const val MY_ANIME_LIST = 1L
        const val ANILIST = 2L
        const val SHIKIMORI = 4L
        const val OTHER_TRACKER = 5L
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
    private lateinit var resolver: AniSkipMalIdResolver

    @BeforeEach
    fun setUp() {
        resolvedAniList.clear()
        resolver = AniSkipMalIdResolver(
            myAnimeListId = MY_ANIME_LIST,
            aniListId = ANILIST,
            resolveAniList = { id ->
                resolvedAniList += id
                0L
            },
        )
    }

    @Test
    fun `myanimelist track after an ignored tracker is used`() {
        val malId = resolver.resolve(
            tracks = listOf(track(OTHER_TRACKER, 0L), track(MY_ANIME_LIST, 42L)),
        )

        malId shouldBe 42L
    }

    @Test
    fun `anilist remote id resolved through graphql is used`() {
        val resolving = AniSkipMalIdResolver(
            myAnimeListId = MY_ANIME_LIST,
            aniListId = ANILIST,
            resolveAniList = { it + 10L },
        )

        val malId = resolving.resolve(tracks = listOf(track(ANILIST, 7L)))

        malId shouldBe 17L
    }

    @Test
    fun `a failing anilist resolution falls through to a later track`() {
        val malId = resolver.resolve(
            tracks = listOf(
                track(ANILIST, 3L),
                track(MY_ANIME_LIST, 99L),
            ),
        )

        malId shouldBe 99L
        resolvedAniList shouldBe listOf(3L)
    }

    @Test
    fun `trackers without mal id are ignored`() {
        val malId = resolver.resolve(
            tracks = listOf(track(SHIKIMORI, 55L), track(OTHER_TRACKER, 56L)),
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
                track(MY_ANIME_LIST, 11L),
                track(MY_ANIME_LIST, 22L),
            ),
        )

        malId shouldBe 11L
    }

    @Test
    fun `the injected ids decide which trackers are recognised`() {
        val resolving = AniSkipMalIdResolver(
            myAnimeListId = SHIKIMORI,
            aniListId = OTHER_TRACKER,
            resolveAniList = { 0L },
        )

        resolving.resolve(tracks = listOf(track(MY_ANIME_LIST, 99L))) shouldBe null
        resolving.resolve(tracks = listOf(track(ANILIST, 99L))) shouldBe null
        resolving.resolve(tracks = listOf(track(SHIKIMORI, 77L))) shouldBe 77L
    }

    @Test
    fun `myanimelist tracks never reach the anilist resolver`() {
        resolver.resolve(tracks = listOf(track(MY_ANIME_LIST, 42L)))

        resolvedAniList shouldBe emptyList()
    }
}
