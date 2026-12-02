package eu.kanade.domain.extension.anime.interactor

import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import mihon.domain.extension.anime.interactor.UpdateAnimeExtensionStores
import tachiyomi.core.common.util.system.logcat

/**
 * Refreshes the extension stores, making sure the built-in store is registered first.
 *
 * Registering before refreshing gives a failed registration a second chance: the regular update
 * flow retries it instead of waiting for the next app start. A failed registration must never stop
 * the refresh of the stores the user already has.
 */
class RefreshAnimeExtensionStores(
    private val ensureDefaultStore: EnsureDefaultAnimeExtensionStore,
    private val updateStores: UpdateAnimeExtensionStores,
) {
    suspend operator fun invoke() {
        try {
            ensureDefaultStore().onFailure {
                logcat(LogPriority.ERROR, it) { "Failed to set up the built-in extension repository" }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A failed registration must not stop the refresh of the stores the user already has.
            logcat(LogPriority.ERROR, e) { "Failed to set up the built-in extension repository" }
        }
        updateStores()
    }
}
