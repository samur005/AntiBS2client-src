package net.antibs.client.data

import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class MasqueTest {
    // synthetic DER-looking blobs (0x30 SEQUENCE + filler), not real keys
    private val priv = Base64.getEncoder().encodeToString(byteArrayOf(0x30) + ByteArray(120) { (it * 7 + 3).toByte() })
    private val pub = Base64.getEncoder().encodeToString(byteArrayOf(0x30) + ByteArray(90) { (it * 5 + 1).toByte() })
    private fun enc(s: String) = LinkParser.pctEncode(s)

    @Test fun keyCheck() {
        assertTrue(Masque.isKey(priv)); assertTrue(Masque.isKey(pub))
        assertFalse(Masque.isKey("")); assertFalse(Masque.isKey("not base64!")); assertFalse(Masque.isKey(priv.dropLast(1)))
        assertFalse(Masque.isKey(Base64.getEncoder().encodeToString(ByteArray(60) { 1 })))   // not a DER SEQUENCE
    }

    @Test fun linkRoundTrip() {
        val link = "masque://${enc(priv)}@162.159.198.1:443?publickey=${enc(pub)}&address=172.16.0.2%2F32%2C2606%3A4700%3A%3A2%2F128&network=h2&sni=example.com&mtu=1280#WARP%20MQ"
        val p = LinkParser.parseXray(link)!!
        assertEquals("masque", p.protocol); assertEquals("WARP MQ", p.remarks)
        assertEquals("162.159.198.1", p.server); assertEquals(443, p.port)
        assertEquals(priv, p.secretKey); assertEquals(pub, p.publicKey)
        assertEquals("h2", p.network); assertEquals("example.com", p.sni); assertEquals(1280, p.mtu)
        assertEquals("172.16.0.2" to "2606:4700::2", Masque.addresses(p.localAddress))
        val again = LinkParser.parseXray(Masque.share(p))!!
        assertEquals(p.copy(), again)
        // plain '+' and '/' in the key (unencoded) still parse; default mode h3, port 443
        val raw = LinkParser.parseXray("masque://$priv@[2606:4700::1]?publickey=$pub&ip=172.16.0.2")!!
        assertEquals(priv, raw.secretKey); assertEquals("2606:4700::1", raw.server); assertEquals(443, raw.port); assertEquals("h3", raw.network)
        assertNull(LinkParser.parseXray("masque://$priv@host:443?address=172.16.0.2"))      // no server key
        assertNull(LinkParser.parseXray("masque://short@host:443?publickey=$pub"))
    }

    @Test fun mihomoMapping() {
        val p = Masque.profile("mq", "162.159.198.1", 443, priv, pub, "172.16.0.2/32, 2606:4700::2/128", "h3", null, 1280)
        val j = MihomoConfigBuilder.proxy(p)
        fun s(k: String) = j[k]?.jsonPrimitive?.content
        assertEquals("masque", s("type")); assertEquals(priv, s("private-key")); assertEquals(pub, s("public-key"))
        assertEquals("172.16.0.2", s("ip")); assertEquals("2606:4700::2", s("ipv6")); assertEquals("1280", s("mtu"))
        assertNull(j["network"]); assertEquals("true", s("udp"))
        val l4 = MihomoConfigBuilder.proxy(p.copy(network = "h3-l4proxy", localAddress = null))
        assertEquals("h3-l4proxy", l4["network"]?.jsonPrimitive?.content); assertEquals("false", l4["udp"]?.jsonPrimitive?.content)
        val bad = runCatching { MihomoConfigBuilder.proxy(p.copy(localAddress = null)) }.exceptionOrNull()
        assertTrue(bad!!.message!!.contains("адрес туннеля"))
        assertTrue(runCatching { MihomoConfigBuilder.proxy(p.copy(secretKey = "x")) }.isFailure)
        assertTrue(ProtocolSupport.isMihomo("masque"))
    }

    @Test fun formErrors() {
        assertTrue(Masque.errors("1.1.1.1", "443", priv, pub, "172.16.0.2/32", "h3", "").isEmpty())
        assertTrue(Masque.errors("1.1.1.1", "443", priv, pub, "", "h3-l4proxy", "").isEmpty())
        val e = Masque.errors("", "0", "x", "", "", "h2", "900")
        assertEquals(6, e.size)
    }

    @Test fun clashImport() {
        val yaml = """
            proxies:
              - name: "warp-mq"
                type: masque
                server: 162.159.198.1
                port: 443
                private-key: $priv
                public-key: $pub
                ip: 172.16.0.2
                ipv6: 2606:4700::2
                mtu: 1280
                network: h2
                udp: true
              - name: "juicity"
                type: juicity
                server: j.example.com
                port: 443
        """.trimIndent()
        val list = ClashImport.profiles(yaml)
        assertEquals(1, list.size)                 // juicity is not supported and is skipped
        val p = list[0]
        assertEquals("masque", p.protocol); assertEquals("warp-mq", p.remarks); assertEquals("h2", p.network)
        assertEquals(priv, p.secretKey); assertEquals("172.16.0.2" to "2606:4700::2", Masque.addresses(p.localAddress))
    }

    @Test fun singBoxEndpointImport() {
        val json = """{"endpoints":[{"type":"masque","tag":"mq","server":"162.159.198.1","server_port":443,
            "private_key":"$priv","peer_public_key":"$pub","address":["172.16.0.2/32","2606:4700::2/128"],
            "http_version":2,"mtu":1280,"tls":{"enabled":true,"server_name":"consumer-masque.cloudflareclient.com"}}],
            "outbounds":[{"type":"direct","tag":"direct"}]}"""
        assertTrue(SingBoxImport.looksLike(json))
        val p = SingBoxImport.profiles(json).single()
        assertEquals("masque", p.protocol); assertEquals("h2", p.network); assertEquals(Masque.DEFAULT_SNI, p.sni)
        assertNotNull(p.localAddress)
    }

    @Test fun subscriptionLine() {
        val body = "masque://${enc(priv)}@162.159.198.1:443?publickey=${enc(pub)}&ip=172.16.0.2#MQ\n"
        val entry = LinkParser.parse(body.trim())!!
        assertEquals("masque", entry.xray!!.protocol)
        assertEquals(ProtocolSupport.ENGINE_MIHOMO, ProtocolSupport.engineFor("masque"))
    }

    @Test fun pingRouteTreatsHttp3AsUdp() {
        assertTrue(PingRoute.isUdp("masque", "h3", null))
        assertTrue(PingRoute.isUdp("masque", "h3-l4proxy", null))
        assertFalse(PingRoute.isUdp("masque", "h2", null))
        assertEquals("icmp", PingRoute.method("tcp", "masque", "h3", null))
    }
}
