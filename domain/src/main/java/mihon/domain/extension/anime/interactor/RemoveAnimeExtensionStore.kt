package mihon.domain.extension.anime.interactor

import mihon.domain.extension.anime.model.DefaultAnimeExtensionStore
import mihon.domain.extension.anime.repository.AnimeExtensionStoreRepository
import tachiyomi.core.common.preference.Preference

class RemoveAnimeExtensionStore(
    private val repository: AnimeExtensionStoreRepository,
    private val defaultStoreRemoved: Preference<Boolean>,
) {
    suspend operator fun invoke(indexUrl: String) {
        repository.remove(indexUrl)

        // Removing the built-in store is a deliberate decision: remember it so the next start
        // does not silently add it back. Custom repositories must not set this flag.
        if (DefaultAnimeExtensionStore.isDefaultStore(indexUrl)) {
            defaultStoreRemoved.set(true)
        }
    }
}
