package eu.kanade.tachiyomi.extension.anime.installer

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ActivePackageInstallerSessionTest {

    @Test
    fun `destroy after a terminal result does not abandon the committed session again`() {
        var abandonCalls = 0
        val session = ActivePackageInstallerSession<String>(abandonSession = { abandonCalls++ })
        session.start("download", 7)

        session.complete()
        session.abandon()

        session.value shouldBe null
        abandonCalls shouldBe 0
    }

    @Test
    fun `an inaccessible session cannot crash cleanup`() {
        val session = ActivePackageInstallerSession<String>(
            abandonSession = { throw SecurityException("Caller has no access to session $it") },
        )
        session.start("download", 2058924270)

        val result = runCatching { session.abandon() }

        result.exceptionOrNull() shouldBe null
        session.value shouldBe null
    }
}
