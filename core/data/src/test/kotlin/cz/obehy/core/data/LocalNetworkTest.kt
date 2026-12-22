package cz.obehy.core.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import cz.obehy.core.model.AppMode
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.net.InetAddress

class LocalNetworkTest {
    @get:Rule
    val folder = TemporaryFolder()

    private class Network(
        override var isAllowed: Boolean,
        private val place: ServerPlace,
    ) : LocalNetwork {
        override suspend fun placeOf(url: String) = place
    }

    private fun place(
        vararg addresses: String,
        onThisNetwork: Boolean = false,
    ) = placeOf(addresses.map { InetAddress.getByName(it) }) { onThisNetwork }

    @Test
    fun `private addresses are local`() {
        listOf(
            "10.0.0.5",
            "172.16.42.14",
            "192.168.1.2",
            "169.254.1.1",
            "100.64.0.1",
            "100.127.255.1",
            "fd12:3456::1",
            "fe80::1",
        ).forEach { assertEquals(it, ServerPlace.Local, place(it)) }
    }

    @Test
    fun `public addresses are public`() {
        listOf("8.8.8.8", "172.32.0.1", "100.128.0.1", "2a01:4f8::1", "127.0.0.1", "::1").forEach {
            assertEquals(it, ServerPlace.Public, place(it))
        }
    }

    @Test
    fun `a public address on the phone's own network is local`() {
        assertEquals(ServerPlace.Local, place("2a01:4f8::1", onThisNetwork = true))
    }

    @Test
    fun `one local address is enough`() {
        assertEquals(ServerPlace.Local, place("8.8.8.8", "192.168.1.2"))
    }

    @Test
    fun `a name that leads nowhere is unknown`() {
        assertEquals(ServerPlace.Unknown, place())
    }

    @Test
    fun `names only the local network knows`() {
        listOf("nas.local", "NAS.Local.", "nas").forEach { assertTrue(it, isLocalName(it)) }
        listOf("motis.example.org", "local.example.org", "192.168.1.2", "fd12::1", "localhost").forEach {
            assertFalse(it, isLocalName(it))
        }
    }

    @Test
    fun `asked for unless the server is public or it's allowed already`() =
        runTest {
            assertTrue(Network(false, ServerPlace.Local).shouldAskFor(URL))
            assertTrue(Network(false, ServerPlace.Unknown).shouldAskFor(URL))
            assertFalse(Network(false, ServerPlace.Public).shouldAskFor(URL))
            assertFalse(Network(true, ServerPlace.Local).shouldAskFor(URL))
        }

    @Test
    fun `blamed only for a server that is surely local`() =
        runTest {
            assertTrue(Network(false, ServerPlace.Local).isKeptFrom(URL))
            assertFalse(Network(false, ServerPlace.Unknown).isKeptFrom(URL))
            assertFalse(Network(true, ServerPlace.Local).isKeptFrom(URL))
        }

    @Test
    fun `the user is told when their own server is blocked, until it's allowed or dismissed`() =
        runTest {
            val settings =
                SettingsRepository(
                    PreferenceDataStoreFactory.create(scope = backgroundScope) {
                        folder.root.resolve("settings.preferences_pb")
                    },
                )
            val network = Network(false, ServerPlace.Local)
            val access = OwnServerAccess(settings, network)
            settings.setMode(AppMode.MotisOnly)
            access.requestFailed(IOException())
            assertFalse("Transitous isn't the user's own", access.isBlocked.value)

            settings.setCustomMotisUrl(URL)
            access.requestFailed(IllegalStateException())
            assertFalse("the server answered", access.isBlocked.value)
            access.requestFailed(IOException())
            assertTrue(access.isBlocked.value)

            network.isAllowed = true
            access.recheck()
            assertFalse(access.isBlocked.value)

            network.isAllowed = false
            access.dismiss()
            access.requestFailed(IOException())
            assertFalse("dismissed", access.isBlocked.value)
        }

    private companion object {
        const val URL = "https://motis.example.org/"
    }
}
