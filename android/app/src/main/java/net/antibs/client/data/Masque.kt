package net.antibs.client.data

import java.util.Base64

/**
 * MASQUE (RFC 9484 CONNECT-IP over HTTP/3 or HTTP/2, as used by Cloudflare WARP) — dialed by mihomo 1.19.34's
 * `masque` outbound inside libmhx.so. Keys are base64 DER: an ECDSA P-256 private key (SEC1/PKCS#8) and the
 * endpoint's PKIX public key.
 *
 * Profile mapping (XrayProfile): secretKey = private key, publicKey = endpoint key, localAddress = tunnel IPv4/IPv6
 * (comma separated, /prefix allowed), mtu, sni, insecure, network = h3 | h2 | h3-l4proxy, path = CONNECT-IP URI.
 *
 * Share link (compatible with Rawline's): masque://<private-key>@host:port?publickey=…&address=…&network=h2&sni=…&mtu=…#name
 */
object Masque {
    const val PROTOCOL = "masque"
    const val DEFAULT_SNI = "consumer-masque.cloudflareclient.com"
    val MODES = listOf("h3", "h2", "h3-l4proxy")

    /** Strict base64 (padding included) of a non-trivial DER blob, as mihomo decodes it with StdEncoding. */
    fun isKey(s: String?): Boolean {
        val t = s?.trim().orEmpty()
        if (t.length < 40 || t.length % 4 != 0) return false
        return try {
            val der = Base64.getDecoder().decode(t)
            der.size >= 32 && der[0] == 0x30.toByte()
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    fun mode(raw: String?): String = when (raw?.trim()?.lowercase()) {
        "h2", "http2", "2" -> "h2"
        "h3-l4proxy", "l4proxy", "l4" -> "h3-l4proxy"
        else -> "h3"
    }

    /** "172.16.0.2/32, 2606:…/128" → (v4, v6) without prefixes. */
    fun addresses(local: String?): Pair<String?, String?> {
        val list = local.orEmpty().split(',', ' ', ';').map { it.trim().substringBefore('/') }.filter { it.isNotEmpty() }
        return list.firstOrNull { !it.contains(':') } to list.firstOrNull { it.contains(':') }
    }

    fun errors(server: String, port: String, privateKey: String, publicKey: String, localAddress: String, mode: String, mtu: String): List<String> = buildList {
        if (server.isBlank()) add("адрес")
        if (port.toIntOrNull() !in 1..65535) add("порт")
        if (!isKey(privateKey)) add("приватный ключ (base64 DER)")
        if (!isKey(publicKey)) add("публичный ключ сервера (base64 DER)")
        val (v4, v6) = addresses(localAddress)
        if (mode(mode) != "h3-l4proxy" && v4 == null && v6 == null) add("адрес туннеля (IPv4 и/или IPv6)")
        if (mtu.isNotBlank() && mtu.toIntOrNull() !in 1280..1500) add("MTU (1280–1500)")
    }

    fun profile(
        name: String, server: String, port: Int, privateKey: String, publicKey: String, localAddress: String?,
        mode: String?, sni: String?, mtu: Int?, insecure: Boolean = false, uri: String? = null, congestion: String? = null,
    ): XrayProfile = XrayProfile(
        remarks = name.ifBlank { server }, protocol = PROTOCOL, server = server.trim().removePrefix("[").removeSuffix("]"), port = port,
        secretKey = privateKey.trim(), publicKey = publicKey.trim(),
        localAddress = localAddress?.trim()?.ifBlank { null },
        network = mode(mode), security = "tls",
        sni = sni?.trim()?.ifBlank { null }, mtu = mtu, insecure = insecure,
        path = uri?.trim()?.ifBlank { null }, congestionControl = congestion?.trim()?.ifBlank { null },
    )

    fun parseLink(link: String): XrayProfile? {
        val p = LinkParser.split(link) ?: return null
        if (p.scheme != PROTOCOL || p.host.isEmpty()) return null
        val q = p.query
        fun g(vararg k: String) = k.firstNotNullOfOrNull { q[it]?.ifBlank { null } }
        val priv = LinkParser.pctDecode(p.userInfo.orEmpty()).substringBefore(':').ifBlank { null } ?: g("private-key", "privatekey", "private_key") ?: return null
        val pub = g("publickey", "public-key", "public_key", "pbk") ?: return null
        val addr = listOfNotNull(g("address", "addresses"), g("ip"), g("ipv6")).joinToString(",").ifBlank { null }
        val mode = g("network", "mode") ?: g("http_version", "http-version")
        return profile(
            name = p.fragment.ifEmpty { p.host }, server = p.host, port = if (p.port > 0) p.port else 443,
            privateKey = priv, publicKey = pub, localAddress = addr, mode = mode,
            sni = g("sni", "servername", "server_name"), mtu = g("mtu")?.toIntOrNull(),
            insecure = listOf("insecure", "allowInsecure", "skip-cert-verify").any { q[it] == "1" || q[it].equals("true", true) },
            uri = g("uri"), congestion = g("cc", "congestion-controller", "congestion_control"),
        ).takeIf { isKey(it.secretKey) && isKey(it.publicKey) }
    }

    fun share(p: XrayProfile): String {
        require(p.protocol == PROTOCOL)
        val q = ArrayList<String>()
        q.add("publickey=${LinkParser.pctEncode(p.publicKey.orEmpty())}")
        p.localAddress?.let { q.add("address=${LinkParser.pctEncode(it.replace(" ", ""))}") }
        if (p.network != "h3") q.add("network=${p.network}")
        p.sni?.let { q.add("sni=${LinkParser.pctEncode(it)}") }
        p.mtu?.let { q.add("mtu=$it") }
        p.path?.let { q.add("uri=${LinkParser.pctEncode(it)}") }
        if (p.insecure) q.add("insecure=1")
        val host = if (p.server.contains(':')) "[${p.server}]" else p.server
        val frag = if (p.remarks.isNotEmpty()) "#${LinkParser.pctEncode(p.remarks)}" else ""
        return "masque://${LinkParser.pctEncode(p.secretKey.orEmpty())}@$host:${p.port}?${q.joinToString("&")}$frag"
    }

    /** Clash.Meta `type: masque` mapping. */
    fun fromClash(name: String?, server: String, port: Int, m: (String) -> String?): XrayProfile? {
        val priv = m("private-key") ?: return null
        val pub = m("public-key") ?: return null
        val addr = listOfNotNull(m("ip"), m("ipv6")).joinToString(",")
        return profile(
            name = name ?: server, server = server, port = port, privateKey = priv, publicKey = pub, localAddress = addr,
            mode = m("network"), sni = m("sni"), mtu = m("mtu")?.toIntOrNull(),
            insecure = m("skip-cert-verify").let { it == "true" || it == "1" }, uri = m("uri"),
            congestion = m("congestion-controller"),
        )
    }
}
