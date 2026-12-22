package cz.obehy.feature.onboarding

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import cz.obehy.core.data.LocalNetwork
import cz.obehy.core.data.MotisServerChecker
import cz.obehy.core.data.ServerCheckStep
import cz.obehy.core.data.ServerPlace
import cz.obehy.core.data.SettingsRepository
import cz.obehy.core.network.MotisJson
import cz.obehy.core.network.apiClient
import cz.obehy.core.network.motis.MotisApi
import io.ktor.client.engine.mock.MockEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

/** When the wizard asks for the local network. The server never answers here. */
class CustomServerViewModelTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val network =
        object : LocalNetwork {
            override var isAllowed = false
            var place = ServerPlace.Local

            override suspend fun placeOf(url: String) = place
        }
    private var tries = 0

    private val viewModel by lazy {
        CustomServerViewModel(
            SettingsRepository(PreferenceDataStoreFactory.create { folder.root.resolve("settings.preferences_pb") }),
            MotisServerChecker(Dispatchers.Unconfined) { url ->
                val engine =
                    MockEngine {
                        tries++
                        throw IOException("no way there")
                    }
                MotisApi(apiClient(engine, MotisJson, "test")) { url }
            },
            network,
        )
    }

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun check() {
        viewModel.open()
        viewModel.type("nas.local")
        viewModel.check()
    }

    private suspend fun failure() = viewModel.wizard.first { it is ServerWizard.Failed } as ServerWizard.Failed

    @Test
    fun `a server that may be local is tried only after asking`() =
        runTest {
            check()

            assertEquals(
                ServerWizard.Checking("https://nas.local/", ServerCheckStep.Server, asking = true),
                viewModel.wizard.value,
            )
            assertEquals(0, tries)
        }

    @Test
    fun `refused, it's tried all the same and the failure says why`() =
        runTest {
            check()
            viewModel.answered()

            assertEquals(ServerWizard.Failed("https://nas.local/", ServerCheckStep.Server, blocked = true), failure())
            assertEquals(1, tries)
        }

    @Test
    fun `allowed after failing, it's tried again`() =
        runTest {
            check()
            viewModel.answered()
            failure()
            viewModel.recheck()
            assertEquals("still not allowed", 1, tries)

            network.isAllowed = true
            viewModel.recheck()

            viewModel.wizard.first { it is ServerWizard.Failed && !it.blocked }
            assertEquals(2, tries)
        }

    @Test
    fun `a public server is tried without asking, and its failure isn't blamed on the permission`() =
        runTest {
            network.place = ServerPlace.Public
            check()

            assertFalse(failure().blocked)
        }
}
