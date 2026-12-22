package cz.obehy.core.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.net.UnknownHostException
import javax.inject.Inject
import javax.inject.Singleton

/** Where a server is, as far as its address tells. */
enum class ServerPlace {
    /** On the network the phone is on: since Android 17, out of reach without the permission for it. */
    Local,

    Public,

    /** Its name leads nowhere right now, so it may be either. */
    Unknown,
}

/** Whether the app may reach servers on the local network, and which ones are there. */
interface LocalNetwork {
    /** Always so before Android 17, which made it a permission. */
    val isAllowed: Boolean

    suspend fun placeOf(url: String): ServerPlace
}

/** Whether to ask for the permission before trying the server at [url]. */
suspend fun LocalNetwork.shouldAskFor(url: String): Boolean = !isAllowed && placeOf(url) != ServerPlace.Public

/** Whether it's the missing permission that keeps the app from the server at [url]. */
suspend fun LocalNetwork.isKeptFrom(url: String): Boolean = !isAllowed && placeOf(url) == ServerPlace.Local

@Singleton
internal class AndroidLocalNetwork
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
    ) : LocalNetwork {
        override val isAllowed: Boolean
            get() =
                Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK) ==
                    PackageManager.PERMISSION_GRANTED

        override suspend fun placeOf(url: String): ServerPlace =
            withContext(Dispatchers.IO) {
                val host = URI(url).host.removeSurrounding("[", "]")
                if (isLocalName(host)) ServerPlace.Local else placeOf(addressesOf(host), ::isOnThisNetwork)
            }

        private fun addressesOf(host: String): List<InetAddress> =
            try {
                InetAddress.getAllByName(host).toList()
            } catch (_: UnknownHostException) {
                emptyList()
            }

        /** A public address can be next door too: with IPv6, every device at home has one. */
        private fun isOnThisNetwork(address: InetAddress): Boolean {
            val connectivity = context.getSystemService<ConnectivityManager>() ?: return false
            val network = connectivity.activeNetwork ?: return false
            // A VPN's routes say nothing about what's nearby.
            if (connectivity.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) !=
                false
            ) {
                return false
            }
            val routes = connectivity.getLinkProperties(network)?.routes.orEmpty()
            return routes.any { !it.isDefaultRoute && it.matches(address) }
        }
    }

/** A name only the local network can know: `nas.local`, or a bare `nas`. */
internal fun isLocalName(host: String): Boolean {
    val name = host.removeSuffix(".").lowercase()
    val isAddress = ':' in name
    return !isAddress && name != "localhost" && (name.endsWith(".local") || '.' !in name)
}

/** Where a server with these [addresses] is; one local address is enough, as any may be the one tried. */
internal fun placeOf(
    addresses: List<InetAddress>,
    isOnThisNetwork: (InetAddress) -> Boolean,
): ServerPlace =
    when {
        addresses.isEmpty() -> ServerPlace.Unknown
        addresses.any { !it.isLoopbackAddress && (it.isPrivate() || isOnThisNetwork(it)) } -> ServerPlace.Local
        else -> ServerPlace.Public
    }

private fun InetAddress.isPrivate(): Boolean {
    val first = address[0].toInt() and 0xff
    val second = address[1].toInt() and 0xff
    return isSiteLocalAddress ||
        isLinkLocalAddress ||
        // What providers share between their customers, 100.64.0.0/10.
        (this is Inet4Address && first == 100 && second in 64..127) ||
        // IPv6's own private addresses, fc00::/7.
        (this is Inet6Address && first and 0xfe == 0xfc)
}
