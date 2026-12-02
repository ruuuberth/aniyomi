package eu.kanade.domain.extension.anime.interactor

import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import mihon.domain.extension.anime.model.AnimeExtensionStore
import mihon.domain.extension.anime.repository.AnimeExtensionStoreRepository
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import tachiyomi.core.common.preference.Preference
import java.io.IOException

/**
 * Frozen acceptance tests for the built-in anime-repo initialization (issue #18).
 * The interactor must exist in `eu.kanade.domain.extension.anime.interactor` with:
 *
 * ```
 * class EnsureDefaultAnimeExtensionStore(
 *     private val repository: AnimeExtensionStoreRepository,
 *     private val preferences: SourcePreferences,
 * ) {
 *     suspend operator fun invoke(): Result<Unit>
 * }
 * ```
 *
 * and `SourcePreferences` must expose `defaultAnimeExtensionStoreRemoved(): Preference<Boolean>`.
 * The failure of the network insert must be *returned*, never thrown, so the app start cannot be
 * blocked by it.
 */
class EnsureDefaultAnimeExtensionStoreTest {

    private val repository = FakeAnimeExtensionStoreRepository()
    private val preferences: SourcePreferences = mockk()
    private lateinit var removedFlag: Preference<Boolean>
    private lateinit var interactor: EnsureDefaultAnimeExtensionStore

    @BeforeEach
    fun setUp() {
        removedFlag = FakeBooleanPreference(false)
        every { preferences.defaultAnimeExtensionStoreRemoved() } returns removedFlag
        interactor = EnsureDefaultAnimeExtensionStore(repository, preferences)
    }

    @Test
    fun `registers the built in store exactly once on a fresh install`() = runTest {
        interactor.invoke().isSuccess shouldBe true

        repository.insertCalls shouldContainExactly listOf(BUILT_IN_REPO_URL)
        repository.getAll().map { it.indexUrl } shouldContainExactly listOf(BUILT_IN_INDEX_PB)
    }

    @Test
    fun `does not register a second copy when the install already has the store`() = runTest {
        interactor.invoke()

        interactor.invoke().isSuccess shouldBe true

        repository.insertCalls shouldContainExactly listOf(BUILT_IN_REPO_URL)
    }

    @Test
    fun `preserves user repositories of an existing install`() = runTest {
        repository.seed(store(CUSTOM_REPO_URL))

        interactor.invoke().isSuccess shouldBe true

        repository.insertCalls shouldContainExactly listOf(BUILT_IN_REPO_URL)
        repository.getAll().map { it.indexUrl } shouldContainExactly listOf(CUSTOM_REPO_URL, BUILT_IN_INDEX_PB)
    }

    @Test
    fun `existing repo json url is not duplicated`() = runTest {
        repository.seed(store(BUILT_IN_REPO_URL))

        interactor.invoke().isSuccess shouldBe true

        repository.insertCalls.shouldBeEmpty()
        repository.getAll().map { it.indexUrl } shouldContainExactly listOf(BUILT_IN_REPO_URL)
    }

    @Test
    fun `existing canonical index url is not duplicated`() = runTest {
        repository.seed(store(BUILT_IN_INDEX_PB))

        interactor.invoke().isSuccess shouldBe true

        repository.insertCalls.shouldBeEmpty()
        repository.getAll().map { it.indexUrl } shouldContainExactly listOf(BUILT_IN_INDEX_PB)
    }

    @Test
    fun `existing legacy index url is not duplicated`() = runTest {
        repository.seed(store(BUILT_IN_LEGACY_URL))

        interactor.invoke().isSuccess shouldBe true

        repository.insertCalls.shouldBeEmpty()
        repository.getAll().map { it.indexUrl } shouldContainExactly listOf(BUILT_IN_LEGACY_URL)
    }

    @Test
    fun `user removal of the built in store is not reverted`() = runTest {
        removedFlag.set(true)

        interactor.invoke().isSuccess shouldBe true

        repository.insertCalls.shouldBeEmpty()
    }

    @Test
    fun `network failure is returned and keeps the previous state`() = runTest {
        repository.seed(store(CUSTOM_REPO_URL))
        repository.failInsertWith = IOException("offline")

        interactor.invoke().isFailure shouldBe true

        repository.insertCalls shouldContainExactly listOf(BUILT_IN_REPO_URL)
        repository.getAll().map { it.indexUrl } shouldContainExactly listOf(CUSTOM_REPO_URL)
    }

    /**
     * Mimics the production repository: `insert(repo.json)` stores the store under its canonical
     * `index.pb` URL, mirroring the `index_v2` redirect done by `AnimeExtensionStoreService.fetch`.
     */
    private class FakeAnimeExtensionStoreRepository : AnimeExtensionStoreRepository {
        private val stores = mutableListOf<AnimeExtensionStore>()
        val insertCalls = mutableListOf<String>()
        var failInsertWith: Exception? = null

        fun seed(store: AnimeExtensionStore) {
            stores += store
        }

        override suspend fun insert(indexUrl: String): Result<Unit> {
            insertCalls += indexUrl
            failInsertWith?.let { return Result.failure(it) }
            stores += store(indexUrl.replace("/repo.json", "/index.pb"))
            return Result.success(Unit)
        }

        override suspend fun getAll(): List<AnimeExtensionStore> = stores.toList()

        override suspend fun insertFromPreference(indexUrl: String, name: String): Unit = TODO()
        override suspend fun refreshAll(): Unit = TODO()
        override suspend fun fetchExtensions(): List<AnimeExtension.Available> = TODO()
        override fun getAllAsFlow(): Flow<List<AnimeExtensionStore>> = emptyFlow()
        override fun getCountAsFlow(): Flow<Long> = emptyFlow()
        override suspend fun remove(indexUrl: String): Unit = TODO()
    }

    private class FakeBooleanPreference(value: Boolean) : Preference<Boolean> {
        private val state = MutableStateFlow(value)

        override fun key(): String = REMOVED_KEY
        override fun get(): Boolean = state.value
        override fun set(value: Boolean) {
            state.value = value
        }

        override fun isSet(): Boolean = get() != defaultValue()
        override fun delete() {
            state.value = defaultValue()
        }

        override fun defaultValue(): Boolean = false
        override fun changes(): Flow<Boolean> = emptyFlow()
        override fun stateIn(scope: CoroutineScope): StateFlow<Boolean> = state
    }

    private companion object {
        // The entry point published by the repo and verified with curl before writing this test.
        const val BUILT_IN_REPO_URL = "https://raw.githubusercontent.com/ruuuberth/anime-repo/repo/repo.json"
        const val BUILT_IN_INDEX_PB = "https://raw.githubusercontent.com/ruuuberth/anime-repo/repo/index.pb"
        const val BUILT_IN_LEGACY_URL = "https://raw.githubusercontent.com/ruuuberth/anime-repo/repo/index.min.json"
        const val CUSTOM_REPO_URL = "https://example.com/anime-extensions/repo.json"
        const val REMOVED_KEY = "default_anime_extension_store_removed"

        fun store(indexUrl: String) = AnimeExtensionStore(
            indexUrl = indexUrl,
            name = "Test",
            badgeLabel = "Test",
            signingKey = "signing-key",
            contact = AnimeExtensionStore.Contact(website = "https://example.com", discord = null),
            isLegacy = indexUrl.endsWith("index.min.json"),
            extensionListUrl = null,
        )
    }
}
