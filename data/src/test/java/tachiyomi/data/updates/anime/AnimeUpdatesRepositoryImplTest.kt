package tachiyomi.data.updates.anime

import androidx.paging.PagingSource
import app.cash.sqldelight.ExecutableQuery
import app.cash.sqldelight.Query
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dataanime.Animehistory
import dataanime.Animes
import dataanime.Episodes
import eu.kanade.tachiyomi.animesource.model.AnimeUpdateStrategy
import eu.kanade.tachiyomi.animesource.model.FetchType
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import mihon.core.common.extensions.EMPTY
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.data.AnimeUpdateStrategyColumnAdapter
import tachiyomi.data.DateColumnAdapter
import tachiyomi.data.FetchTypeColumnAdapter
import tachiyomi.data.MemoColumnAdapter
import tachiyomi.data.StringListColumnAdapter
import tachiyomi.data.handlers.anime.AnimeDatabaseHandler
import tachiyomi.mi.data.AnimeDatabase

class AnimeUpdatesRepositoryImplTest {

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var database: AnimeDatabase
    private lateinit var repository: AnimeUpdatesRepositoryImpl
    private var animeId = 0L

    @BeforeEach
    fun setUp() {
        driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
        AnimeDatabase.Schema.create(driver)
        database = AnimeDatabase(
            driver = driver,
            animehistoryAdapter = Animehistory.Adapter(
                last_seenAdapter = DateColumnAdapter,
            ),
            animesAdapter = Animes.Adapter(
                genreAdapter = StringListColumnAdapter,
                update_strategyAdapter = AnimeUpdateStrategyColumnAdapter,
                fetch_typeAdapter = FetchTypeColumnAdapter,
                memoAdapter = MemoColumnAdapter,
            ),
            episodesAdapter = Episodes.Adapter(
                memoAdapter = MemoColumnAdapter,
            ),
        )
        repository = AnimeUpdatesRepositoryImpl(TestAnimeDatabaseHandler(database))
    }

    @AfterEach
    fun tearDown() {
        driver.close()
    }

    @Test
    fun `an episode without an upload date is a new update`() = runTest {
        insertAnime()
        insertEpisode(url = "undated", dateUpload = 0L, dateFetch = 2_000L)

        repository.awaitWithSeen(seen = false, after = 1_000L, limit = 10)
            .map { it.episodeName }
            .shouldContainExactly(listOf("undated"))
    }

    @Test
    fun `an episode without an upload date fetched before the marker is not a new update`() = runTest {
        insertAnime()
        insertEpisode(url = "undated", dateUpload = 0L, dateFetch = 500L)

        repository.awaitWithSeen(seen = false, after = 1_000L, limit = 10)
            .shouldBeEmpty()
    }

    @Test
    fun `an old upload date is still filtered by the upload date`() = runTest {
        insertAnime()
        insertEpisode(url = "dated", dateUpload = 900L, dateFetch = 2_000L)

        repository.awaitWithSeen(seen = false, after = 1_000L, limit = 10)
            .shouldBeEmpty()
    }

    @Test
    fun `a recent upload date is still a new update`() = runTest {
        insertAnime()
        insertEpisode(url = "dated", dateUpload = 1_500L, dateFetch = 2_000L)

        repository.awaitWithSeen(seen = false, after = 1_000L, limit = 10)
            .map { it.episodeName }
            .shouldContainExactly(listOf("dated"))
    }

    @Test
    fun `the updates feed applies the same rule as the seen status query`() = runTest {
        insertAnime()
        insertEpisode(url = "undated", dateUpload = 0L, dateFetch = 2_000L)
        insertEpisode(url = "old-upload", dateUpload = 900L, dateFetch = 2_000L)

        repository.subscribeAllAnimeUpdates(after = 1_000L, limit = 10)
            .toList()
            .single()
            .map { it.episodeName }
            .shouldContainExactly(listOf("undated"))
    }

    private fun insertAnime() {
        database.animesQueries.insert(
            source = 1L,
            url = "anime",
            artist = null,
            author = null,
            description = null,
            genre = null,
            title = "Test anime",
            status = 0L,
            thumbnailUrl = null,
            favorite = true,
            lastUpdate = null,
            nextUpdate = null,
            initialized = true,
            viewerFlags = 0L,
            episodeFlags = 0L,
            coverLastModified = 0L,
            dateAdded = 0L,
            updateStrategy = AnimeUpdateStrategy.ALWAYS_UPDATE,
            calculateInterval = 7L,
            version = 0L,
            fetchType = FetchType.Episodes,
            parentId = null,
            seasonFlags = 0L,
            seasonNumber = -1.0,
            seasonSourceOrder = 0L,
            backgroundUrl = null,
            backgroundLastModified = 0L,
            memo = JsonObject.EMPTY,
        )
        animeId = database.animesQueries.selectLastInsertedRowId().executeAsOne()
    }

    private fun insertEpisode(url: String, dateUpload: Long, dateFetch: Long) {
        database.episodesQueries.insert(
            animeId = animeId,
            url = url,
            name = url,
            scanlator = null,
            seen = false,
            bookmark = false,
            lastSecondSeen = 0L,
            totalSeconds = 0L,
            episodeNumber = 1.0,
            sourceOrder = 0L,
            dateFetch = dateFetch,
            dateUpload = dateUpload,
            version = 1L,
            summary = null,
            previewUrl = null,
            fillermark = false,
            memo = JsonObject.EMPTY,
        )
    }

    private class TestAnimeDatabaseHandler(
        private val database: AnimeDatabase,
    ) : AnimeDatabaseHandler {
        override suspend fun <T> await(
            inTransaction: Boolean,
            block: suspend AnimeDatabase.() -> T,
        ): T = block(database)

        override suspend fun <T : Any> awaitList(
            inTransaction: Boolean,
            block: suspend AnimeDatabase.() -> Query<T>,
        ): List<T> = block(database).executeAsList()

        override suspend fun <T : Any> awaitOne(
            inTransaction: Boolean,
            block: suspend AnimeDatabase.() -> Query<T>,
        ): T = block(database).executeAsOne()

        override suspend fun <T : Any> awaitOneExecutable(
            inTransaction: Boolean,
            block: suspend AnimeDatabase.() -> ExecutableQuery<T>,
        ): T = throw UnsupportedOperationException()

        override suspend fun <T : Any> awaitOneOrNull(
            inTransaction: Boolean,
            block: suspend AnimeDatabase.() -> Query<T>,
        ): T? = block(database).executeAsOneOrNull()

        override suspend fun <T : Any> awaitOneOrNullExecutable(
            inTransaction: Boolean,
            block: suspend AnimeDatabase.() -> ExecutableQuery<T>,
        ): T? = throw UnsupportedOperationException()

        override fun <T : Any> subscribeToList(
            block: AnimeDatabase.() -> Query<T>,
        ): Flow<List<T>> = flowOf(block(database).executeAsList())

        override fun <T : Any> subscribeToOne(
            block: AnimeDatabase.() -> Query<T>,
        ): Flow<T> = throw UnsupportedOperationException()

        override fun <T : Any> subscribeToOneOrNull(
            block: AnimeDatabase.() -> Query<T>,
        ): Flow<T?> = throw UnsupportedOperationException()

        override fun <T : Any> subscribeToPagingSource(
            countQuery: AnimeDatabase.() -> Query<Long>,
            queryProvider: AnimeDatabase.(Long, Long) -> Query<T>,
        ): PagingSource<Long, T> = throw UnsupportedOperationException()
    }
}
