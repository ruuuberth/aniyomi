package eu.kanade.domain.extension.anime.interactor

import eu.kanade.domain.source.service.SourcePreferences
import mihon.domain.extension.anime.model.DefaultAnimeExtensionStore
import mihon.domain.extension.anime.repository.AnimeExtensionStoreRepository

/**
 * Registers the built-in store (`ruuuberth/anime-repo`) the first time the app runs in a
 * installation, so a fresh install can discover its extensions without any manual setup.
 *
 * The interactor is idempotent: it keeps existing repositories untouched, recognizes the built-in
 * store under any of its equivalent URLs, honors a deliberate removal, and returns a network
 * failure instead of throwing so the app start cannot be blocked. A failed registration is retried
 * on the next start and by the regular store updates.
 */
class EnsureDefaultAnimeExtensionStore(
    private val repository: AnimeExtensionStoreRepository,
    private val preferences: SourcePreferences,
) {
    suspend operator fun invoke(): Result<Unit> {
        if (preferences.defaultAnimeExtensionStoreRemoved().get()) return Result.success(Unit)
        if (repository.getAll().any { DefaultAnimeExtensionStore.isDefaultStore(it.indexUrl) }) {
            return Result.success(Unit)
        }
        return repository.insert(DefaultAnimeExtensionStore.REPO_JSON_URL)
    }
}
