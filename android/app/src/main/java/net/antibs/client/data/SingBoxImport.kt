package net.antibs.client.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * sing-box JSON (one config, an array of configs, or a bare outbound) → runnable profiles.
 * Routing, inbounds and unknown outbound types are not imported as working hosts.
 */
object SingBoxImport {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val skipAlways = setOf("direct", "block", "dns", "selector", "urltest", "tun", "redirect", "tproxy", "nat")

    fun looksLike(text: String): Boolean = root(text)?.let { looksLike(it) } == true

    fun looksLike(el: JsonElement): Boolean = when (el) {
        is JsonObject -> when {
            el["profiles"] != null || el["subscriptionName"] != null -> false
            el["outbounds"] is JsonArray || el["endpoints"] is JsonArray ->
                listOf("outbounds", "endpoints").flatMap { k -> (el[k] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty() }
                    .any { it.str("type") != null && it.str("protocol") == null }
            else -> el.str("type") != null && el.str("protocol") == null && (el.str("server") != null || el["server_port"] != null)
        }
        is JsonArray -> el.mapNotNull { it as? JsonObject }.any { looksLike(it) }
        else -> false
    }

    fun entries(text: String, subscriptionId: String?): List<ServerEntry> =
        profiles(text).map { p ->
            ServerEntry(
                id = LinkParser.stableId("sb", (subscriptionId ?: "") + p.protocol + p.server + p.port + p.remarks),
                engine = EngineKind.XRAY, name = p.remarks, subscriptionId = subscriptionId, xray = p,
            )
        }

    fun profiles(text: String): List<XrayProfile> {
        val el = root(text) ?: return emptyList()
        return when (el) {
            is JsonObject -> profilesOf(el)
            is JsonArray -> el.mapNotNull { it as? JsonObject }.flatMap { profilesOf(it) }
            else -> emptyList()
        }
    }

    private fun root(text: String): JsonElement? =
        try { json.parseToJsonElement(text.trim().removePrefix("\uFEFF")) } catch (_: Exception) { null }

    private fun profilesOf(obj: JsonObject): List<XrayProfile> {
        // sing-box 1.11+ keeps WireGuard / MASQUE under "endpoints"
        val endpoints = (obj["endpoints"] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        val outs = ((obj["outbounds"] as? JsonArray)?.mapNotNull { it as? JsonObject }?.plus(endpoints)
            ?: endpoints.ifEmpty { null }
            ?: listOf(obj).takeIf { obj.str("type") != null } ?: return emptyList())
        val byTag = outs.associateBy { it.str("tag").orEmpty() }
        val detourTargets = outs.mapNotNull { it.str("detour") }.toSet()
        val out = ArrayList<XrayProfile>()
        for (o in outs) {
            val type = o.str("type")?.lowercase() ?: continue
            if (type in skipAlways) continue
            if (type == "shadowtls") {
                // Merged into the Shadowsocks outbound that detours through this tag.
                if (o.str("tag") in detourTargets) continue
                shadowTls(o, inner = null)?.let { out.add(it) }
                continue
            }
            if (type == "shadowsocks") {
                val hop = o.str("detour")?.let { byTag[it] }
                if (hop?.str("type")?.lowercase() == "shadowtls") {
                    shadowTls(hop, inner = o)?.let { out.add(it) }
                    continue
                }
            }
            // SOCKS/HTTP can be a real proxy outbound (not just an inbound).
            if (type == "socks" || type == "http") {
                if (o.str("server") == null) continue
            }
            map(o)?.let { out.add(it) }
        }
        return out
    }

    private fun map(o: JsonObject): XrayProfile? {
        val type = o.str("type")?.lowercase() ?: return null
        return when (type) {
            "shadowsocks" -> ss(o)
            "trojan" -> trojan(o)
            "vmess" -> vmess(o)
            "vless" -> vless(o)
            "hysteria2" -> hysteria2(o)
            "hysteria" -> hysteria1(o)
            "tuic" -> tuic(o)
            "anytls" -> anytls(o)
            "ssh" -> ssh(o)
            "naive" -> naive(o)
            "snell" -> snell(o)
            "socks" -> socks(o)
            "http" -> http(o)
            "wireguard" -> wireguard(o)
            "mieru" -> mieru(o)
            "masque" -> masque(o)
            else -> null
        }
    }

    private fun ss(o: JsonObject): XrayProfile? {
        val host = o.str("server") ?: return null
        val port = o.int("server_port") ?: return null
        val method = o.str("method") ?: return null
        val password = o.str("password") ?: return null
        val plugin = (o.str("plugin") ?: "").lowercase()
        if (plugin.contains("shadow-tls") || plugin.contains("shadowtls")) {
            val opts = o.obj("plugin_opts") ?: emptyObj()
            return XrayProfile(
                remarks = name(o, host), protocol = "shadowtls", server = host, port = port,
                password = opts.str("password") ?: o.str("plugin_password") ?: return null,
                protoVersion = opts.int("version") ?: 3,
                method = method, innerPassword = password, network = "tcp", security = "tls",
                sni = opts.str("host", "server_name", "sni"),
                fingerprint = opts.str("fingerprint") ?: "chrome",
            )
        }
        if (plugin.isNotEmpty()) return null
        return XrayProfile(remarks = name(o, host), protocol = "shadowsocks", server = host, port = port, method = method, password = password, network = "tcp")
    }

    private fun shadowTls(st: JsonObject, inner: JsonObject?): XrayProfile? {
        val host = st.str("server") ?: return null
        val port = st.int("server_port") ?: return null
        val tls = st.obj("tls")
        val utls = tls?.obj("utls")
        return XrayProfile(
            remarks = name(inner ?: st, host), protocol = "shadowtls", server = host, port = port,
            password = st.str("password"),
            protoVersion = st.int("version") ?: 3,
            method = inner?.str("method"),
            innerPassword = inner?.str("password"),
            network = "tcp", security = "tls",
            sni = tls?.str("server_name", "sni") ?: st.str("server_name", "sni"),
            fingerprint = utls?.str("fingerprint") ?: "chrome",
            insecure = tls?.bool("insecure") == true,
        )
    }

    private fun trojan(o: JsonObject): XrayProfile? {
        val host = o.str("server") ?: return null
        val port = o.int("server_port") ?: return null
        return transport(
            XrayProfile(remarks = name(o, host), protocol = "trojan", server = host, port = port, password = o.str("password") ?: return null, security = "tls"),
            o,
        )
    }

    private fun vmess(o: JsonObject): XrayProfile? {
        val host = o.str("server") ?: return null
        val port = o.int("server_port") ?: return null
        return transport(
            XrayProfile(remarks = name(o, host), protocol = "vmess", server = host, port = port, id = o.str("uuid") ?: return null, method = o.str("security") ?: "auto"),
            o,
        )
    }

    private fun vless(o: JsonObject): XrayProfile? {
        val host = o.str("server") ?: return null
        val port = o.int("server_port") ?: return null
        val tls = o.obj("tls")
        val reality = tls?.obj("reality")
        val security = when {
            reality?.bool("enabled") == true -> "reality"
            tls?.bool("enabled") == true -> "tls"
            else -> null
        }
        return transport(
            XrayProfile(
                remarks = name(o, host), protocol = "vless", server = host, port = port,
                id = o.str("uuid") ?: return null, encryption = "none", flow = o.str("flow"),
                security = security,
                publicKey = reality?.str("public_key"), shortId = reality?.str("short_id"),
            ),
            o,
        )
    }

    private fun hysteria2(o: JsonObject): XrayProfile? {
        val host = o.str("server") ?: return null
        val port = o.int("server_port") ?: return null
        val tls = o.obj("tls")
        val obfs = o.obj("obfs")
        return XrayProfile(
            remarks = name(o, host), protocol = "hysteria", server = host, port = port,
            password = o.str("password", "auth"), network = "udp", security = "tls",
            sni = tls?.str("server_name"), obfsPassword = obfs?.str("password") ?: o.str("obfs_password"),
            insecure = tls?.bool("insecure") == true,
        )
    }

    private fun hysteria1(o: JsonObject): XrayProfile? {
        val host = o.str("server") ?: return null
        val port = o.int("server_port") ?: return null
        val tls = o.obj("tls")
        return XrayProfile(
            remarks = name(o, host), protocol = "hysteria1", server = host, port = port,
            password = o.str("auth_str", "auth", "password"), network = "udp", security = "tls",
            sni = tls?.str("server_name"),
            bandwidthUp = o.str("up"), bandwidthDown = o.str("down"),
            insecure = tls?.bool("insecure") == true,
        )
    }

    private fun tuic(o: JsonObject): XrayProfile? {
        val host = o.str("server") ?: return null
        val port = o.int("server_port") ?: return null
        val tls = o.obj("tls")
        return XrayProfile(
            remarks = name(o, host), protocol = "tuic", server = host, port = port,
            id = o.str("uuid"), password = o.str("password"), network = "udp", security = "tls",
            sni = tls?.str("server_name"), congestionControl = o.str("congestion_control"),
            udpRelayMode = o.str("udp_relay_mode"),
            insecure = tls?.bool("insecure") == true,
        )
    }

    private fun anytls(o: JsonObject): XrayProfile? {
        val host = o.str("server") ?: return null
        val port = o.int("server_port") ?: return null
        val tls = o.obj("tls")
        return XrayProfile(
            remarks = name(o, host), protocol = "anytls", server = host, port = port,
            password = o.str("password") ?: return null, network = "tcp", security = "tls",
            sni = tls?.str("server_name"), fingerprint = tls?.obj("utls")?.str("fingerprint") ?: "chrome",
            insecure = tls?.bool("insecure") == true,
        )
    }

    private fun ssh(o: JsonObject): XrayProfile? {
        val host = o.str("server") ?: return null
        val port = o.int("server_port") ?: 22
        return XrayProfile(
            remarks = name(o, host), protocol = "ssh", server = host, port = port,
            username = o.str("user") ?: "root", password = o.str("password"),
            privateKey = o.str("private_key"), network = "tcp",
        )
    }

    private fun naive(o: JsonObject): XrayProfile? {
        val host = o.str("server") ?: return null
        val port = o.int("server_port") ?: return null
        return XrayProfile(
            remarks = name(o, host), protocol = "naive", server = host, port = port,
            username = o.str("username"), password = o.str("password"),
            network = if (o.str("network") == "udp" || o.bool("quic") == true) "quic" else "tcp",
            security = "tls", sni = o.obj("tls")?.str("server_name"),
        )
    }

    private fun snell(o: JsonObject): XrayProfile? {
        val host = o.str("server") ?: return null
        val port = o.int("server_port") ?: return null
        return XrayProfile(
            remarks = name(o, host), protocol = "snell", server = host, port = port,
            password = o.str("password") ?: return null, network = "tcp",
            protoVersion = o.int("version") ?: 4,
            headerType = o.obj("obfs")?.str("type") ?: o.str("obfs"),
            host = o.obj("obfs")?.str("host"),
        )
    }

    private fun socks(o: JsonObject): XrayProfile? {
        val host = o.str("server") ?: return null
        val port = o.int("server_port") ?: return null
        val ver = o.str("version") ?: o.str("socks_version")
        val proto = if (ver == "4" || ver == "4a") "socks4" else "socks"
        return XrayProfile(
            remarks = name(o, host), protocol = proto, server = host, port = port,
            username = o.str("username"), password = o.str("password"), network = "tcp",
        )
    }

    private fun http(o: JsonObject): XrayProfile? {
        val host = o.str("server") ?: return null
        val port = o.int("server_port") ?: return null
        val tls = o.obj("tls")?.bool("enabled") == true
        return XrayProfile(
            remarks = name(o, host), protocol = if (tls) "https" else "http", server = host, port = port,
            username = o.str("username"), password = o.str("password"),
            security = if (tls) "tls" else null, sni = o.obj("tls")?.str("server_name"), network = "tcp",
        )
    }

    private fun wireguard(o: JsonObject): XrayProfile? {
        if (o["obfs"] != null || o.str("obfs") != null) return null
        val host = o.str("server") ?: return null
        val port = o.int("server_port") ?: return null
        val local = (o["local_address"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.joinToString(",")
            ?: o.str("local_address")
        return XrayProfile(
            remarks = name(o, host), protocol = "wireguard", server = host, port = port,
            secretKey = o.str("private_key"), publicKey = o.str("peer_public_key", "public_key"),
            preSharedKey = o.str("pre_shared_key"), localAddress = local, mtu = o.int("mtu"), network = "udp",
        )
    }

    private fun mieru(o: JsonObject): XrayProfile? {
        val host = o.str("server") ?: return null
        val port = o.int("server_port") ?: return null
        return XrayProfile(
            remarks = name(o, host), protocol = "mieru", server = host, port = port,
            username = o.str("username"), password = o.str("password"),
            mieruTransport = o.str("transport"), network = "tcp",
        )
    }

    /** sing-box-style MASQUE endpoint (as written by Rawline): private_key, peer_public_key, address[], http_version, tls. */
    private fun masque(o: JsonObject): XrayProfile? {
        val host = o.str("server") ?: return null
        val port = o.int("server_port") ?: 443
        val addr = (o["address"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.joinToString(",") ?: o.str("address")
        val tls = o.obj("tls")
        return Masque.profile(
            name = name(o, host), server = host, port = port,
            privateKey = o.str("private_key") ?: return null, publicKey = o.str("peer_public_key", "public_key") ?: return null,
            localAddress = addr, mode = if (o.int("http_version") == 2) "h2" else "h3",
            sni = tls?.str("server_name"), mtu = o.int("mtu"), insecure = tls?.bool("insecure") == true,
        ).takeIf { Masque.isKey(it.secretKey) && Masque.isKey(it.publicKey) }
    }

    private fun transport(base: XrayProfile, o: JsonObject): XrayProfile {
        val tr = o.obj("transport")
        val typ = (tr?.str("type") ?: "tcp").lowercase().let {
            when (it) { "websocket" -> "ws"; "http", "h2" -> "h2"; "mkcp", "kcp" -> "kcp"; else -> it }
        }
        val headers = tr?.obj("headers")
        val host = headers?.str("Host", "host") ?: tr?.str("host")
        val path = tr?.str("path")
        val service = tr?.str("service_name")
        val tls = o.obj("tls")
        val kcp = if (typ == "kcp") {
            val q = LinkedHashMap<String, String>()
            tr?.str("header", "header_type")?.let { q["headerType"] = it }
            tr?.str("seed")?.let { q["seed"] = it }
            tr?.int("mtu")?.let { q["mtu"] = it.toString() }
            tr?.int("tti")?.let { q["tti"] = it.toString() }
            KcpSettings.fromQuery(q)
        } else null
        val security = when {
            base.security != null -> base.security
            tls?.obj("reality")?.bool("enabled") == true -> "reality"
            tls?.bool("enabled") == true -> "tls"
            else -> base.security
        }
        return base.copy(
            network = typ,
            path = path ?: base.path,
            host = host ?: base.host,
            serviceName = service ?: base.serviceName,
            headerType = tr?.str("header", "header_type") ?: base.headerType,
            kcp = kcp,
            security = security,
            sni = tls?.str("server_name") ?: base.sni,
            fingerprint = tls?.obj("utls")?.str("fingerprint") ?: base.fingerprint,
            insecure = base.insecure || tls?.bool("insecure") == true,
            alpn = (tls?.get("alpn") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.joinToString(",") ?: base.alpn,
            publicKey = tls?.obj("reality")?.str("public_key") ?: base.publicKey,
            shortId = tls?.obj("reality")?.str("short_id") ?: base.shortId,
        )
    }

    private fun name(o: JsonObject, host: String) = o.str("tag", "remarks", "name") ?: host

    private fun emptyObj() = JsonObject(emptyMap())

    private fun JsonObject.obj(k: String) = this[k] as? JsonObject
    private fun JsonObject.str(vararg keys: String): String? = keys.firstNotNullOfOrNull { k ->
        when (val v = this[k]) {
            is JsonPrimitive -> v.contentOrNull?.trim()?.ifBlank { null }
            else -> null
        }
    }
    private fun JsonObject.int(k: String): Int? = when (val v = this[k]) {
        is JsonPrimitive -> v.intOrNull ?: v.contentOrNull?.toIntOrNull()
        else -> null
    }
    private fun JsonObject.bool(k: String): Boolean? = when (val v = this[k]) {
        is JsonPrimitive -> v.booleanOrNull ?: v.contentOrNull?.let { it == "true" || it == "1" }
        else -> null
    }
}
