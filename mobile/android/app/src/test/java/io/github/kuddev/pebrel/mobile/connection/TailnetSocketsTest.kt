package io.github.kuddev.pebrel.mobile.connection

import org.junit.Assert.*
import org.junit.Test
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HeldCertificate
import okhttp3.tls.HandshakeCertificates
import java.net.InetSocketAddress

class TailnetSocketsTest {
    @Test fun onlyTailnetIpv4IsRouted() {
        for (host in listOf("100.64.0.1", "100.127.255.254")) assertTrue(TailnetSockets.isTailnet(host))
        for (host in listOf("100.63.255.255", "100.128.0.1", "127.0.0.1", "192.168.1.1", "example.com", "100.64.0.256", "100.64.0.-1")) {
            assertFalse(host, TailnetSockets.isTailnet(host))
        }
    }

    @Test fun routedTlsKeepsOriginalHostVerification() {
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName("100.64.0.1").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        MockWebServer().use { server ->
            server.useHttps(serverTls.sslSocketFactory(), false); server.start()
            val client = OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
                .socketFactory(TailnetSockets.routingFactory { InetSocketAddress("127.0.0.1", server.port) }).build()
            try {
                server.enqueue(MockResponse().setBody("encrypted data"))
                client.newCall(Request.Builder().url("https://100.64.0.1:${server.port}/v1/conversation").build()).execute().use {
                    assertEquals("encrypted data", it.body!!.string())
                }
                val recorded = server.takeRequest()
                assertEquals("100.64.0.1:${server.port}", recorded.getHeader(":authority") ?: recorded.getHeader("Host"))
                assertTrue(runCatching {
                    client.newCall(Request.Builder().url("https://100.64.0.2:${server.port}/").build()).execute().close()
                }.isFailure)
            } finally { client.connectionPool.evictAll(); client.dispatcher.executorService.shutdown() }
        }
    }
}
