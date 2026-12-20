package io.github.kuddev.pebrel.mobile.connection

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.URI
import java.io.IOException
import javax.net.SocketFactory
import okhttp3.OkHttpClient

/** Retain the original HTTPS host/SAN/pin. Only the raw TCP destination is adapted. */
internal object TailnetSockets {
    @Volatile var owner: EmbeddedTailnet? = null
    suspend fun awaitReady(host: String) {
        owner?.takeIf { it.state.value.enabled && isTailnet(host) }?.let { awaitTailnetReady(it.state) }
    }
    fun isTailnet(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4 || parts.any { it.isEmpty() || it.any { c -> c !in '0'..'9' } }) return false
        val bytes = parts.map { it.toIntOrNull() ?: return false }
        return bytes.all { it in 0..255 } && bytes[0] == 100 && bytes[1] in 64..127
    }
    fun client(base: OkHttpClient): OkHttpClient = if (owner?.state?.value?.enabled == true)
        base.newBuilder().socketFactory(factory).proxySelector(object : ProxySelector() {
            override fun select(uri: URI): List<Proxy> = if (isTailnet(uri.host.orEmpty())) listOf(Proxy.NO_PROXY)
                else base.proxySelector.select(uri)
            override fun connectFailed(uri: URI, address: SocketAddress, failure: IOException) = base.proxySelector.connectFailed(uri, address, failure)
        }).build() else base
    val factory: SocketFactory = routingFactory { target ->
        val active = owner
        if (active?.state?.value?.enabled == true && isTailnet(target.hostString))
            InetSocketAddress("127.0.0.1", active.forward(target.hostString, target.port)) else target
    }
    internal fun routingFactory(route: (InetSocketAddress) -> InetSocketAddress): SocketFactory = object : SocketFactory() {
        override fun createSocket(): Socket = object : Socket() {
            override fun connect(endpoint: SocketAddress?, timeout: Int) {
                val target = endpoint as? InetSocketAddress
                super.connect(if (target != null) route(target) else endpoint, timeout)
            }
            override fun connect(endpoint: SocketAddress?) = connect(endpoint, 0)
        }
        override fun createSocket(host: String, port: Int): Socket = createSocket().apply { connect(InetSocketAddress(host, port)) }
        override fun createSocket(host: String, port: Int, local: InetAddress, localPort: Int): Socket =
            createSocket().apply { bind(InetSocketAddress(local, localPort)); connect(InetSocketAddress(host, port)) }
        override fun createSocket(host: InetAddress, port: Int): Socket = createSocket(host.hostAddress!!, port)
        override fun createSocket(host: InetAddress, port: Int, local: InetAddress, localPort: Int): Socket =
            createSocket(host.hostAddress!!, port, local, localPort)
    }
}
