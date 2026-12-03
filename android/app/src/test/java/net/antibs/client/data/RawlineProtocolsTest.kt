package net.antibs.client.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RawlineProtocolsTest {

    @Test fun shadowTlsLinkRoundtrip() {
        val link = "shadowtls://hs-pass@st.example:8443?version=3&sni=www.cloudflare.com&fp=chrome&method=2022-blake3-aes-128-gcm&innerPassword=ss-secret#Demo"
        val p = LinkParser.parseShadowTls(link)!!
        assertEquals("shadowtls", p.protocol)
        assertEquals("st.example", p.server)
        assertEquals(8443, p.port)
        assertEquals("hs-pass", p.password)
        assertEquals(3, p.protoVersion)
        assertEquals("2022-blake3-aes-128-gcm", p.method)
        assertEquals("ss-secret", p.innerPassword)
        assertEquals("www.cloudflare.com", p.sni)
        assertEquals("Demo", p.remarks)
        val back = LinkParser.parseShadowTls(LinkParser.shareShadowTls(p))!!
        assertEquals(p.password, back.password)
        assertEquals(p.innerPassword, back.innerPassword)
        assertEquals(p.method, back.method)
        assertEquals(p.sni, back.sni)
        assertEquals(p.protoVersion, back.protoVersion)
    }

    @Test fun shadowTlsV2WithoutHandshakeRejected() {
        assertNull(LinkParser.parseShadowTls("shadowtls://@st.example:443?version=2&method=aes-256-gcm&innerPassword=x"))
    }

    @Test fun sip002ShadowTlsPlugin() {
        val p = LinkParser.parseShadowsocks(
            "ss://aes-256-gcm:ss-secret@st.example:443?plugin=shadow-tls;password=hs-pass;version=3;host=www.cloudflare.com#stls",
        )!!
        assertEquals("shadowtls", p.protocol)
        assertEquals("hs-pass", p.password)
        assertEquals("ss-secret", p.innerPassword)
        assertEquals("aes-256-gcm", p.method)
        assertEquals("www.cloudflare.com", p.sni)
        assertEquals(3, p.protoVersion)
    }

    @Test fun shadowTlsSingBoxConfigChainsSsToHandshake() {
        val p = XrayProfile(
            remarks = "st", protocol = "shadowtls", server = "st.example", port = 8443,
            password = "hs-pass", protoVersion = 3, method = "aes-256-gcm", innerPassword = "ss-secret",
            network = "tcp", security = "tls", sni = "www.cloudflare.com", fingerprint = "chrome",
        )
        assertTrue(ProtocolSupport.isSingBox("shadowtls"))
        assertTrue(ProtocolSupport.isRunnable("shadowtls"))
        val cfg = Json.parseToJsonElement(
            SingBoxConfigBuilder.toJson(listOf(SingBoxConfigBuilder.Slot(0, p, 1080))),
        ).jsonObject
        val outs = cfg["outbounds"]!!.jsonArray.map { it.jsonObject }
        val ss = outs.first { it["type"]!!.jsonPrimitive.content == "shadowsocks" }
        val st = outs.first { it["type"]!!.jsonPrimitive.content == "shadowtls" }
        assertEquals("aes-256-gcm", ss["method"]!!.jsonPrimitive.content)
        assertEquals("ss-secret", ss["password"]!!.jsonPrimitive.content)
        assertEquals("out-0-stls", ss["detour"]!!.jsonPrimitive.content)
        assertEquals("out-0-stls", st["tag"]!!.jsonPrimitive.content)
        assertEquals(3, st["version"]!!.jsonPrimitive.content.toInt())
        assertEquals("hs-pass", st["password"]!!.jsonPrimitive.content)
        assertEquals("www.cloudflare.com", st["tls"]!!.jsonObject["server_name"]!!.jsonPrimitive.content)
    }

    @Test fun shadowTlsWithoutInnerSsRefused() {
        val p = XrayProfile(
            remarks = "st", protocol = "shadowtls", server = "st.example", port = 443,
            password = "hs", protoVersion = 3, network = "tcp",
        )
        val e = runCatching { SingBoxConfigBuilder.outbound(p, "out-0") }.exceptionOrNull()
        assertNotNull(e)
        assertTrue(e!!.message!!.contains("ShadowTLS"))
    }

    @Test fun mkcpSettingsFilled() {
        val link = "vless://11111111-1111-1111-1111-111111111111@k.example:443?encryption=none&type=kcp&headerType=srtp&seed=abc&mtu=1400&tti=40&uplinkCapacity=8&downlinkCapacity=30&congestion=true#kcp"
        val p = LinkParser.parseXray(link)!!
        assertEquals("kcp", p.network)
        assertEquals("srtp", p.headerType)
        assertEquals("abc", p.kcp!!["seed"])
        assertEquals("1400", p.kcp!!["mtu"])
        val ss = XrayConfigBuilder.streamSettings(p)
        assertEquals("kcp", ss["network"]!!.jsonPrimitive.content)
        val k = ss["kcpSettings"]!!.jsonObject
        assertEquals(1400, k["mtu"]!!.jsonPrimitive.content.toInt())
        assertEquals(40, k["tti"]!!.jsonPrimitive.content.toInt())
        assertEquals(8, k["uplinkCapacity"]!!.jsonPrimitive.content.toInt())
        assertEquals(30, k["downlinkCapacity"]!!.jsonPrimitive.content.toInt())
        assertEquals("true", k["congestion"]!!.jsonPrimitive.content)
        assertEquals("srtp", k["header"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("abc", k["seed"]!!.jsonPrimitive.content)
    }

    @Test fun vmessJsonKeepsKcpHeader() {
        val raw = """{"add":"k.example","port":"443","id":"11111111-1111-1111-1111-111111111111","aid":"0","net":"kcp","type":"utp","seed":"s1","tls":"","ps":"mkcp"}"""
        val link = "vmess://" + java.util.Base64.getEncoder().encodeToString(raw.toByteArray())
        val p = LinkParser.parseVmess(link)!!
        assertEquals("kcp", p.network)
        assertEquals("utp", p.headerType)
        assertEquals("s1", p.kcp!!["seed"])
    }

    @Test fun clashImportsSupportedAndSkipsUnknown() {
        val yaml = """
            proxies:
              - name: "SS"
                type: ss
                server: ss.example
                port: 8388
                cipher: aes-256-gcm
                password: ss-secret
              - name: "STLS"
                type: ss
                server: st.example
                port: 443
                cipher: aes-256-gcm
                password: inner-ss
                plugin: shadow-tls
                plugin-opts:
                  host: www.cloudflare.com
                  password: hs-pass
                  version: 3
              - name: "VLESS-KCP"
                type: vless
                server: k.example
                port: 443
                uuid: 11111111-1111-1111-1111-111111111111
                network: kcp
                kcp-opts:
                  header: srtp
                  seed: abc
                  mtu: 1400
              - name: "Phobos"
                type: wireguard
                server: wg.example
                port: 51820
                private-key: c2VjcmV0S2V5
                public-key: cHVibGljS2V5
                obfs: phobos
              - name: "MASQUE"
                type: masque
                server: m.example
                port: 443
              - name: "Juicity"
                type: juicity
                server: j.example
                port: 443
                uuid: 11111111-1111-1111-1111-111111111111
                password: x
        """.trimIndent()
        val ps = ClashImport.profiles(yaml)
        assertEquals(setOf("shadowsocks", "shadowtls", "vless"), ps.map { it.protocol }.toSet())
        val st = ps.first { it.protocol == "shadowtls" }
        assertEquals("hs-pass", st.password)
        assertEquals("inner-ss", st.innerPassword)
        assertEquals("www.cloudflare.com", st.sni)
        val k = ps.first { it.protocol == "vless" }
        assertEquals("kcp", k.network)
        assertEquals("srtp", k.headerType)
        assertEquals("abc", k.kcp!!["seed"])
        val imported = ImportText.classify(yaml)
        assertTrue(imported is ImportOutcome.Servers)
        assertEquals(3, (imported as ImportOutcome.Servers).entries.size)
    }

    @Test fun singBoxJsonImportsShadowTlsChainAndSkipsUnknown() {
        val body = """
        {
          "outbounds": [
            {
              "type": "shadowsocks",
              "tag": "ss-in",
              "method": "aes-256-gcm",
              "password": "inner-ss",
              "detour": "stls"
            },
            {
              "type": "shadowtls",
              "tag": "stls",
              "server": "st.example",
              "server_port": 8443,
              "version": 3,
              "password": "hs-pass",
              "tls": { "enabled": true, "server_name": "www.cloudflare.com", "utls": { "enabled": true, "fingerprint": "chrome" } }
            },
            { "type": "direct", "tag": "direct" },
            { "type": "masque", "tag": "m", "server": "m.example", "server_port": 443 },
            { "type": "juicity", "tag": "j", "server": "j.example", "server_port": 443, "uuid": "11111111-1111-1111-1111-111111111111", "password": "x" },
            {
              "type": "trojan",
              "tag": "tr",
              "server": "t.example",
              "server_port": 443,
              "password": "secret",
              "tls": { "enabled": true, "server_name": "t.example" }
            }
          ]
        }
        """.trimIndent()
        assertTrue(SingBoxImport.looksLike(body))
        val ps = SingBoxImport.profiles(body)
        assertEquals(setOf("shadowtls", "trojan"), ps.map { it.protocol }.toSet())
        val st = ps.first { it.protocol == "shadowtls" }
        assertEquals("st.example", st.server)
        assertEquals(8443, st.port)
        assertEquals("hs-pass", st.password)
        assertEquals("inner-ss", st.innerPassword)
        assertEquals("aes-256-gcm", st.method)
        val sub = SubscriptionParser.parse(body, "s")!!
        assertEquals(2, sub.servers.size)
    }
}
