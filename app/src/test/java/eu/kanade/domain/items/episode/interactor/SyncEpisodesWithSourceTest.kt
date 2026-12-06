package eu.kanade.domain.items.episode.interactor

import eu.kanade.domain.entries.anime.interactor.UpdateAnime
import eu.kanade.tachiyomi.animesource.AnimeSource
import eu.kanade.tachiyomi.animesource.model.SEpisode
import eu.kanade.tachiyomi.data.download.anime.AnimeDownloadManager
import eu.kanade.tachiyomi.data.download.anime.AnimeDownloadProvider
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.domain.entries.anime.model.Anime
import tachiyomi.domain.items.episode.interactor.GetEpisodesByAnimeId
import tachiyomi.domain.items.episode.interactor.ShouldUpdateDbEpisode
import tachiyomi.domain.items.episode.interactor.UpdateEpisode
import tachiyomi.domain.items.episode.model.Episode
import tachiyomi.domain.items.episode.model.EpisodeUpdate
import tachiyomi.domain.items.episode.repository.EpisodeRepository
import tachiyomi.domain.library.service.LibraryPreferences

class SyncEpisodesWithSourceTest {

    private val episodeRepository = FakeEpisodeRepository()
    private val source: AnimeSource = mockk(relaxed = true)

    private val anime = Anime.create().copy(
        id = 1L,
        source = 1L,
        title = "Test anime",
        favorite = true,
        fetchInterval = 7,
    )

    private val sync = SyncEpisodesWithSource(
        downloadManager = mockk<AnimeDownloadManager>(relaxed = true),
        downloadProvider = mockk<AnimeDownloadProvider>(relaxed = true),
        episodeRepository = episodeRepository,
        shouldUpdateDbEpisode = ShouldUpdateDbEpisode(),
        updateAnime = mockk<UpdateAnime>(relaxed = true),
        updateEpisode = UpdateEpisode(episodeRepository),
        getEpisodesByAnimeId = GetEpisodesByAnimeId(episodeRepository),
        libraryPreferences = mockk<LibraryPreferences>(relaxed = true).also { preferences ->
            every { preferences.markDuplicateSeenEpisodeAsSeen().get() } returns emptySet()
        },
    )

    @BeforeEach
    fun setUp() {
        every { source.id } returns 1L
    }

    @Test
    fun `new episodes without a source upload date keep it unknown`() = runTest {
        val added = sync.await(
            rawSourceEpisodes = listOf(
                sourceEpisode("episode-2", 2f, dateUpload = 0L),
                sourceEpisode("episode-1", 1f, dateUpload = 0L),
            ),
            anime = anime,
            source = source,
        )

        added.shouldHaveSize(2)
        added.map { it.dateUpload } shouldBe listOf(0L, 0L)
    }

    @Test
    fun `an unknown upload date is not borrowed from the newest episode of the batch`() = runTest {
        val uploadDate = 1_700_000_000_000L

        val added = sync.await(
            rawSourceEpisodes = listOf(
                sourceEpisode("episode-2", 2f, dateUpload = uploadDate),
                sourceEpisode("episode-1", 1f, dateUpload = 0L),
            ),
            anime = anime,
            source = source,
        )

        added.map { it.dateUpload } shouldBe listOf(uploadDate, 0L)
    }

    @Test
    fun `a source upload date is kept as is`() = runTest {
        val uploadDate = 1_700_000_000_000L

        val added = sync.await(
            rawSourceEpisodes = listOf(sourceEpisode("episode-1", 1f, dateUpload = uploadDate)),
            anime = anime,
            source = source,
        )

        added.single().dateUpload shouldBe uploadDate
    }

    @Test
    fun `a stored upload date is not cleared when the source does not provide one`() = runTest {
        val storedDate = 1_600_000_000_000L
        episodeRepository.seed(
            Episode.create().copy(
                id = 1L,
                animeId = anime.id,
                url = "episode-1",
                name = "Episode 1",
                episodeNumber = 1.0,
                dateUpload = storedDate,
                version = 1,
            ),
        )

        val added = sync.await(
            rawSourceEpisodes = listOf(sourceEpisode("episode-1", 1f, dateUpload = 0L)),
            anime = anime,
            source = source,
        )

        added.shouldBeEmpty()
        episodeRepository.stored.single().dateUpload shouldBe storedDate
    }

    private fun sourceEpisode(url: String, number: Float, dateUpload: Long): SEpisode {
        return SEpisode.create().apply {
            this.url = url
            name = "Episode $number"
            episode_number = number
            date_upload = dateUpload
        }
    }

    private class FakeEpisodeRepository : EpisodeRepository {

        val stored = mutableListOf<Episode>()
        private var nextId = 1L

        fun seed(episode: Episode) {
            stored.add(episode)
            nextId = maxOf(nextId, episode.id + 1)
        }

        override suspend fun addAllEpisodes(episodes: List<Episode>): List<Episode> {
            return episodes.map {
                val inserted = it.copy(id = nextId++)
                stored.add(inserted)
                inserted
            }
        }

        override suspend fun updateEpisode(episodeUpdate: EpisodeUpdate) {
            updateAllEpisodes(listOf(episodeUpdate))
        }

        override suspend fun updateAllEpisodes(episodeUpdates: List<EpisodeUpdate>) {
            episodeUpdates.forEach { update ->
                val index = stored.indexOfFirst { it.id == update.id }
                if (index == -1) return@forEach

                val current = stored[index]
                stored[index] = current.copy(
                    animeId = update.animeId ?: current.animeId,
                    seen = update.seen ?: current.seen,
                    bookmark = update.bookmark ?: current.bookmark,
                    fillermark = update.fillermark ?: current.fillermark,
                    lastSecondSeen = update.lastSecondSeen ?: current.lastSecondSeen,
                    totalSeconds = update.totalSeconds ?: current.totalSeconds,
                    dateFetch = update.dateFetch ?: current.dateFetch,
                    sourceOrder = update.sourceOrder ?: current.sourceOrder,
                    url = update.url ?: current.url,
                    name = update.name ?: current.name,
                    dateUpload = update.dateUpload ?: current.dateUpload,
                    episodeNumber = update.episodeNumber ?: current.episodeNumber,
                    scanlator = update.scanlator ?: current.scanlator,
                    summary = update.summary ?: current.summary,
                    previewUrl = update.previewUrl ?: current.previewUrl,
                    version = update.version ?: current.version,
                    memo = update.memo ?: current.memo,
                )
            }
        }

        override suspend fun removeEpisodesWithIds(episodeIds: List<Long>) {
            stored.removeAll { it.id in episodeIds }
        }

        override suspend fun getEpisodeByAnimeId(animeId: Long): List<Episode> {
            return stored.filter { it.animeId == animeId }
        }

        override suspend fun getBookmarkedEpisodesByAnimeId(animeId: Long): List<Episode> {
            return getEpisodeByAnimeId(animeId).filter { it.bookmark }
        }

        override suspend fun getEpisodeById(id: Long): Episode? {
            return stored.find { it.id == id }
        }

        override suspend fun getEpisodeByAnimeIdAsFlow(animeId: Long): Flow<List<Episode>> {
            return flowOf(getEpisodeByAnimeId(animeId))
        }

        override suspend fun getEpisodeByUrlAndAnimeId(url: String, animeId: Long): Episode? {
            return stored.find { it.url == url && it.animeId == animeId }
        }
    }
}
