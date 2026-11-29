package mihon.data.extension.anime.repository

import eu.kanade.tachiyomi.extension.anime.model.AnimeExtension
import eu.kanade.tachiyomi.extension.anime.model.selectLatestAnimeExtensions
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.supervisorScope
import logcat.LogPriority
import mihon.data.extension.anime.service.AnimeExtensionStoreService
import mihon.domain.extension.anime.model.AnimeExtensionStore
import mihon.domain.extension.anime.repository.AnimeExtensionStoreRepository
import tachiyomi.core.common.util.system.logcat
import tachiyomi.data.handlers.anime.AnimeDatabaseHandler

class AnimeExtensionStoreRepositoryImpl(
    private val service: AnimeExtensionStoreService,
    private val handler: AnimeDatabaseHandler,
) : AnimeExtensionStoreRepository {
    override suspend fun insert(indexUrl: String): Result<Unit> {
        return service.fetch(indexUrl).mapCatching { upsert(it) }
    }

    override suspend fun insertFromPreference(indexUrl: String, name: String) {
        handler.await {
            extension_storeQueries.upsert(
                indexUrl = indexUrl,
                name = name,
                badgeLabel = name,
                signingKey = "NO_SIGNING_KEY",
                contactWebsite = indexUrl,
                contactDiscord = null,
                isLegacy = false,
                extensionListUrl = null,
            )
        }
    }

    override suspend fun refreshAll() {
        try {
            handler.awaitList { extension_storeQueries.getAll() }.forEach { store ->
                service.fetch(store.index_url)
                    .mapCatching { upsert(it, previousIndexUrl = store.index_url) }
                    .onFailure {
                        logcat(LogPriority.ERROR, it) {
                            "Failed to refresh extension store '${store.name} (${store.index_url})'"
                        }
                    }
            }
        } catch (e: Exception) {
            logcat(LogPriority.ERROR, e)
        }
    }

    private suspend fun upsert(store: AnimeExtensionStore, previousIndexUrl: String? = null) {
        handler.await(inTransaction = true) {
            if (previousIndexUrl != null && previousIndexUrl != store.indexUrl) {
                // A legacy repo.json can redirect to index.pb. Replace its row in the same
                // transaction so the store is not kept twice under both URLs.
                extension_storeQueries.delete(previousIndexUrl)
            }
            extension_storeQueries.upsert(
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
    }

    override suspend fun fetchExtensions(): List<AnimeExtension.Available> {
        return supervisorScope {
            handler.awaitList { extension_storeQueries.getAll(::extensionStoreMapper) }.map { store ->
                async {
                    service.getExtensions(store).onFailure {
                        this@AnimeExtensionStoreRepositoryImpl.logcat(LogPriority.ERROR, it) {
                            "Failed to fetch extensions for store '${store.name} (${store.indexUrl})'"
                        }
                    }
                }
            }
                .awaitAll()
                // A failed store must abort the refresh instead of being treated as an empty
                // catalogue, otherwise the manager clears the valid state it already had.
                .flatMap { it.getOrThrow() }
                // Detection and installation must both consume the same version of a package.
                .selectLatestAnimeExtensions()
        }
    }

    override suspend fun getAll(): List<AnimeExtensionStore> {
        return handler.awaitList { extension_storeQueries.getAll(::extensionStoreMapper) }
    }

    override fun getAllAsFlow(): Flow<List<AnimeExtensionStore>> {
        return handler.subscribeToList { extension_storeQueries.getAll(::extensionStoreMapper) }
    }

    override fun getCountAsFlow(): Flow<Long> {
        return handler.subscribeToOne { extension_storeQueries.getCount() }
    }

    override suspend fun remove(indexUrl: String) {
        return handler.await { extension_storeQueries.delete(indexUrl) }
    }

    private fun extensionStoreMapper(
        indexUrl: String,
        name: String,
        badgeLabel: String,
        signingKey: String,
        contactWebsite: String,
        contactDiscord: String?,
        isLegacy: Boolean,
        extensionListUrl: String?,
    ): AnimeExtensionStore = AnimeExtensionStore(
        indexUrl = indexUrl,
        name = name,
        badgeLabel = badgeLabel,
        signingKey = signingKey,
        contact = AnimeExtensionStore.Contact(
            website = contactWebsite,
            discord = contactDiscord,
        ),
        isLegacy = isLegacy,
        extensionListUrl = extensionListUrl,
    )
}
