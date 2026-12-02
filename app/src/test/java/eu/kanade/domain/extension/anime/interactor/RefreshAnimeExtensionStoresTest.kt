package eu.kanade.domain.extension.anime.interactor

import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.just
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import mihon.domain.extension.anime.interactor.UpdateAnimeExtensionStores
import org.junit.jupiter.api.Test
import java.io.IOException

/**
 * Frozen tests for the store update flow (issue #18): the built-in store must be registered before
 * the stores are refreshed, so a network failure during the app start is retried by the regular
 * update flow instead of waiting for the next app start.
 */
class RefreshAnimeExtensionStoresTest {

    private val ensureDefaultStore = mockk<EnsureDefaultAnimeExtensionStore>()
    private val updateStores = mockk<UpdateAnimeExtensionStores>()

    private val interactor = RefreshAnimeExtensionStores(ensureDefaultStore, updateStores)

    @Test
    fun `registers the built in store before refreshing the stores`() = runTest {
        coEvery { ensureDefaultStore() } returns Result.success(Unit)
        coEvery { updateStores() } just Runs

        interactor()

        coVerifyOrder {
            ensureDefaultStore()
            updateStores()
        }
    }

    @Test
    fun `a failed registration does not stop the store refresh`() = runTest {
        coEvery { ensureDefaultStore() } returns Result.failure(IOException("offline"))
        coEvery { updateStores() } just Runs

        interactor()

        coVerify { updateStores() }
    }
}
