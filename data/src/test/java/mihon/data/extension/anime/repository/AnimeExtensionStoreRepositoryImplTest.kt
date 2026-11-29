package mihon.data.extension.anime.repository

import androidx.paging.PagingSource
import app.cash.sqldelight.ExecutableQuery
import app.cash.sqldelight.Query
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import dataanime.Animehistory
import dataanime.Animes
import dataanime.Episodes
import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.test.runTest
import mihon.data.extension.anime.service.AnimeExtensionStoreService
import mihon.domain.extension.anime.model.AnimeExtensionStore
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
import java.io.IOException

class AnimeExtensionStoreRepositoryImplTest {

    private lateinit var driver: JdbcSqliteDriver
    private lateinit var database: AnimeDatabase
    private lateinit var handler: AnimeDatabaseHandler
    private lateinit var service: AnimeExtensionStoreService
    private lateinit var repository: AnimeExtensionStoreRepositoryImpl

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
        handler = TestAnimeDatabaseHandler(database)
        service = mockk()
        repository = AnimeExtensionStoreRepositoryImpl(service, handler)
    }

    @AfterEach
    fun tearDown() {
        driver.close()
    }

    @Test
    fun `legacy repo is replaced by its canonical index`() = runTest {
        insertStore(legacyStore)
        coEvery { service.fetch(legacyStore.indexUrl) } returns Result.success(canonicalStore)

        repository.refreshAll()

        repository.getAll().map { it.indexUrl } shouldContainExactly listOf(canonicalStore.indexUrl)
    }

    @Test
    fun `duplicate package is exposed once with the newest version`() = runTest {
        insertStore(legacyStore)
        insertStore(canonicalStore)
        coEvery { service.getExtensions(legacyStore) } returns Result.success(listOf(available(32, legacyStore)))
        coEvery { service.getExtensions(canonicalStore) } returns Result.success(listOf(available(33, canonicalStore)))

        val extensions = repository.fetchExtensions()

        extensions.size shouldBe 1
        extensions.single().versionCode shouldBe 33
    }

    @Test
    fun `store failure is propagated instead of becoming an empty catalogue`() = runTest {
        insertStore(canonicalStore)
        coEvery { service.getExtensions(canonicalStore) } returns Result.failure(IOException("offline"))

        shouldThrow<IOException> {
            repository.fetchExtensions()
        }
    }

    private fun insertStore(store: AnimeExtensionStore) {
        database.extension_storeQueries.upsert(
            indexUrl = store.indexUrl,
            name = store.name,
            badgeLabel = store.badgeLabel,
            signingKey = store.signingKey,
            contactWebsite = store.contact.website,
            contactDiscord = store.contact.discord,
            isLegacy = store.isLegacy,
            extensionListUrl = store.extensionListUrl,
        )
    }

    private fun available(versionCode: Long, store: AnimeExtensionStore) = AnimeExtension.Available(
        name = "AnimeYT.es",
        pkgName = "eu.kanade.tachiyomi.animeextension.es.animeytes",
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
        ): Flow<List<T>> = throw UnsupportedOperationException()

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

    private companion object {
        val legacyStore = AnimeExtensionStore(
            indexUrl = "https://example.com/repo.json",
            name = "Test",
            badgeLabel = "Test",
            signingKey = "key",
            contact = AnimeExtensionStore.Contact("https://example.com", null),
            isLegacy = true,
            extensionListUrl = null,
        )
        val canonicalStore = AnimeExtensionStore(
            indexUrl = "https://example.com/index.pb",
            name = "Test",
            badgeLabel = "Test",
            signingKey = "key",
            contact = AnimeExtensionStore.Contact("https://example.com", null),
            isLegacy = false,
            extensionListUrl = null,
        )
    }
}
