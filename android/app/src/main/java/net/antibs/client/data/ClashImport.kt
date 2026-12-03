package net.antibs.client.data

/**
 * Clash / mihomo YAML `proxies:` → profiles the app can actually run.
 * Unknown types are skipped (they are not invented as working hosts).
 */
object ClashImport {
    fun looksLike(text: String): Boolean = SnellFormats.looksLikeClash(text)

    fun profiles(text: String): List<XrayProfile> = MiniYaml.proxies(text).mapNotNull { proxy(it) }

    fun proxy(m: Map<String, Any?>): XrayProfile? {
        val type = str(m, "type")?.lowercase() ?: return null
        return when (type) {
            "snell" -> SnellFormats.clashProxy(m)
            "ss", "shadowsocks" -> ss(m)
            "ssr", "shadowsocksr" -> ssr(m)
            "vmess" -> vmess(m)
            "vless" -> vless(m)
            "trojan" -> trojan(m)
            "hysteria2", "hy2" -> hysteria2(m)
            "hysteria", "hysteria1" -> hysteria1(m)
            "tuic" -> tuic(m)
            "wireguard" -> wireguard(m)
            "ssh" -> ssh(m)
            "socks5", "socks" -> socks(m)
            "http", "https" -> http(m)
            "anytls" -> anytls(m)
            "naive", "naiveproxy" -> naive(m)
            "mieru" -> mieru(m)
            "shadowtls", "shadow-tls" -> shadowTls(m)
            "masque" -> masque(m)
            else -> null
        }
    }

    private fun str(m: Map<String, Any?>, vararg keys: String): String? =
        keys.firstNotNullOfOrNull { k ->
            when (val v = m[k]) {
                null -> null
                is Map<*, *> -> null
                is List<*> -> v.joinToString(",")
                else -> v.toString().trim().ifBlank { null }
            }
        }

    private fun bool(m: Map<String, Any?>, vararg keys: String): Boolean =
        keys.any { k -> str(m, k)?.lowercase() in setOf("true", "1", "yes") }

    private fun port(m: Map<String, Any?>): Int? = str(m, "port")?.toIntOrNull()?.takeIf { it in 1..65535 }

    private fun hostOf(m: Map<String, Any?>): String? = str(m, "server")?.removePrefix("[")?.removeSuffix("]")

    private fun nameOf(m: Map<String, Any?>, host: String) = str(m, "name") ?: host

    @Suppress("UNCHECKED_CAST")
    private fun map(m: Map<String, Any?>, key: String): Map<String, Any?>? = m[key] as? Map<String, Any?>

    private fun ss(m: Map<String, Any?>): XrayProfile? {
        val host = hostOf(m) ?: return null
        val port = port(m) ?: return null
        val method = str(m, "cipher", "method")?.lowercase() ?: return null
        val password = str(m, "password") ?: return null
        val plugin = str(m, "plugin")?.lowercase().orEmpty()
        val opts = map(m, "plugin-opts") ?: map(m, "plugin_opts") ?: emptyMap()
        if (plugin.isNotEmpty() && "shadow-tls" !in plugin && "shadowtls" !in plugin) return null
        if (plugin.contains("shadow-tls") || plugin.contains("shadowtls")) {
            return XrayProfile(
                remarks = nameOf(m, host), protocol = "shadowtls", server = host, port = port,
                password = str(opts, "password") ?: return null,
                protoVersion = str(opts, "version")?.toIntOrNull()?.coerceIn(1, 3) ?: 3,
                method = method, innerPassword = password, network = "tcp", security = "tls",
                sni = str(opts, "host", "servername", "sni"),
                fingerprint = str(opts, "fingerprint", "fp") ?: "chrome",
                insecure = bool(opts, "skip-cert-verify", "insecure"),
            )
        }
        return XrayProfile(
            remarks = nameOf(m, host), protocol = "shadowsocks", server = host, port = port,
            method = method, password = password, network = "tcp",
        )
    }

    private fun ssr(m: Map<String, Any?>): XrayProfile? {
        val host = hostOf(m) ?: return null
        val port = port(m) ?: return null
        return XrayProfile(
            remarks = nameOf(m, host), protocol = "ssr", server = host, port = port,
            method = str(m, "cipher", "method")?.lowercase(), password = str(m, "password"),
            ssrProtocol = str(m, "protocol"), ssrProtocolParam = str(m, "protocol-param", "protocolparam"),
            ssrObfs = str(m, "obfs"), ssrObfsParam = str(m, "obfs-param", "obfsparam"),
            network = "tcp",
        )
    }

    private fun transport(p: XrayProfile, m: Map<String, Any?>): XrayProfile {
        val net = when (str(m, "network", "net")?.lowercase()) {
            null, "", "raw", "tcp" -> "tcp"
            "splithttp" -> "xhttp"
            "http", "h2" -> "h2"
            "mkcp", "kcp" -> "kcp"
            "websocket" -> "ws"
            else -> str(m, "network", "net")!!.lowercase()
        }
        val ws = map(m, "ws-opts") ?: map(m, "ws_opts")
        val grpc = map(m, "grpc-opts") ?: map(m, "grpc_opts")
        val kcp = map(m, "kcp-opts") ?: map(m, "kcp_opts")
        val path = str(ws ?: emptyMap(), "path") ?: str(m, "path")
        val headers = map(ws ?: emptyMap(), "headers")
        val host = str(headers ?: emptyMap(), "Host", "host")
            ?: str(ws ?: emptyMap(), "Host", "host")
            ?: str(m, "host", "ws-host")
        val service = str(grpc ?: emptyMap(), "grpc-service-name", "serviceName")
        val header = str(kcp ?: emptyMap(), "header", "headerType") ?: str(m, "headerType")
        val kcpMap = if (net == "kcp") {
            val raw = (kcp ?: emptyMap()).mapNotNull { (k, v) -> v?.toString()?.let { k to it } }.toMap()
            val q = raw + listOfNotNull(header?.let { "headerType" to it }, str(kcp ?: emptyMap(), "seed")?.let { "seed" to it }).toMap()
            KcpSettings.fromQuery(q)
        } else null
        return p.copy(
            network = net,
            path = path ?: p.path,
            host = host ?: p.host,
            serviceName = service ?: p.serviceName,
            headerType = header ?: p.headerType,
            kcp = kcpMap,
            sni = str(m, "servername", "sni", "server-name") ?: p.sni,
            fingerprint = str(m, "client-fingerprint", "fp") ?: p.fingerprint,
            insecure = p.insecure || bool(m, "skip-cert-verify", "insecure", "allowInsecure"),
            alpn = str(m, "alpn") ?: p.alpn,
        )
    }

    private fun vmess(m: Map<String, Any?>): XrayProfile? {
        val host = hostOf(m) ?: return null
        val port = port(m) ?: return null
        val id = str(m, "uuid", "id") ?: return null
        val tls = str(m, "tls")
        val base = XrayProfile(
            remarks = nameOf(m, host), protocol = "vmess", server = host, port = port, id = id,
            method = str(m, "cipher") ?: "auto",
            security = if (tls.equals("true", true) || tls == "1" || tls.equals("tls", true)) "tls" else null,
        )
        return transport(base, m)
    }

    private fun vless(m: Map<String, Any?>): XrayProfile? {
        val host = hostOf(m) ?: return null
        val port = port(m) ?: return null
        val id = str(m, "uuid", "id") ?: return null
        val reality = map(m, "reality-opts") ?: map(m, "reality_opts")
        val security = when {
            reality != null || str(m, "security")?.equals("reality", true) == true -> "reality"
            bool(m, "tls") || str(m, "tls").equals("tls", true) || str(m, "security")?.equals("tls", true) == true -> "tls"
            else -> str(m, "security")
        }
        val base = XrayProfile(
            remarks = nameOf(m, host), protocol = "vless", server = host, port = port, id = id,
            encryption = "none", flow = str(m, "flow"), security = security,
            publicKey = str(reality ?: emptyMap(), "public-key", "publicKey", "public_key") ?: str(m, "public-key", "pbk", "public_key"),
            shortId = str(reality ?: emptyMap(), "short-id", "shortId") ?: str(m, "short-id", "sid"),
        )
        return transport(base, m)
    }

    private fun trojan(m: Map<String, Any?>): XrayProfile? {
        val host = hostOf(m) ?: return null
        val port = port(m) ?: return null
        val password = str(m, "password") ?: return null
        val base = XrayProfile(
            remarks = nameOf(m, host), protocol = "trojan", server = host, port = port, password = password,
            security = "tls",
        )
        return transport(base, m)
    }

    private fun hysteria2(m: Map<String, Any?>): XrayProfile? {
        val host = hostOf(m) ?: return null
        val port = port(m) ?: return null
        return XrayProfile(
            remarks = nameOf(m, host), protocol = "hysteria", server = host, port = port,
            password = str(m, "password", "auth"), network = "udp", security = "tls",
            sni = str(m, "sni", "servername"), obfsPassword = str(m, "obfs-password", "obfsPassword"),
            insecure = bool(m, "skip-cert-verify"),
        )
    }

    private fun hysteria1(m: Map<String, Any?>): XrayProfile? {
        val host = hostOf(m) ?: return null
        val port = port(m) ?: return null
        return XrayProfile(
            remarks = nameOf(m, host), protocol = "hysteria1", server = host, port = port,
            password = str(m, "auth-str", "auth_str", "password"), network = "udp", security = "tls",
            sni = str(m, "sni"), obfsPassword = str(m, "obfs"),
            bandwidthUp = str(m, "up", "uplink"), bandwidthDown = str(m, "down", "downlink"),
            insecure = bool(m, "skip-cert-verify"),
        )
    }

    private fun tuic(m: Map<String, Any?>): XrayProfile? {
        val host = hostOf(m) ?: return null
        val port = port(m) ?: return null
        return XrayProfile(
            remarks = nameOf(m, host), protocol = "tuic", server = host, port = port,
            id = str(m, "uuid"), password = str(m, "password"), network = "udp", security = "tls",
            sni = str(m, "sni"), congestionControl = str(m, "congestion-controller", "congestion_control"),
            udpRelayMode = str(m, "udp-relay-mode", "udp_relay_mode"),
            insecure = bool(m, "skip-cert-verify"),
        )
    }

    private fun wireguard(m: Map<String, Any?>): XrayProfile? {
        val host = hostOf(m) ?: str(m, "endpoint")?.substringBeforeLast(':') ?: return null
        val port = port(m) ?: str(m, "endpoint")?.substringAfterLast(':')?.toIntOrNull() ?: return null
        // Obfuscated WG (Phobos / wgobfs) is not in the stock cores — skip rather than import a broken plain WG.
        if (str(m, "obfs", "obfs-type", "obfs_type") != null) return null
        if (map(m, "obfs") != null) return null
        return XrayProfile(
            remarks = nameOf(m, host), protocol = "wireguard", server = host, port = port,
            secretKey = str(m, "private-key", "private_key", "secretKey"),
            publicKey = str(m, "public-key", "public_key", "publicKey"),
            preSharedKey = str(m, "preshared-key", "pre_shared_key", "presharedKey"),
            localAddress = str(m, "ip", "ipv6", "address"),
            mtu = str(m, "mtu")?.toIntOrNull(),
            network = "udp",
        )
    }

    private fun ssh(m: Map<String, Any?>): XrayProfile? {
        val host = hostOf(m) ?: return null
        val port = port(m) ?: return null
        return XrayProfile(
            remarks = nameOf(m, host), protocol = "ssh", server = host, port = port,
            username = str(m, "user", "username") ?: "root", password = str(m, "password"),
            privateKey = str(m, "private-key", "private_key"), network = "tcp",
        )
    }

    private fun socks(m: Map<String, Any?>): XrayProfile? {
        val host = hostOf(m) ?: return null
        val port = port(m) ?: return null
        return XrayProfile(
            remarks = nameOf(m, host), protocol = "socks", server = host, port = port,
            username = str(m, "username", "user"), password = str(m, "password"), network = "tcp",
        )
    }

    private fun http(m: Map<String, Any?>): XrayProfile? {
        val host = hostOf(m) ?: return null
        val port = port(m) ?: return null
        val tls = bool(m, "tls") || str(m, "type") == "https"
        return XrayProfile(
            remarks = nameOf(m, host), protocol = if (tls) "https" else "http", server = host, port = port,
            username = str(m, "username", "user"), password = str(m, "password"),
            security = if (tls) "tls" else null, sni = str(m, "sni"), network = "tcp",
            insecure = bool(m, "skip-cert-verify"),
        )
    }

    private fun anytls(m: Map<String, Any?>): XrayProfile? {
        val host = hostOf(m) ?: return null
        val port = port(m) ?: return null
        return XrayProfile(
            remarks = nameOf(m, host), protocol = "anytls", server = host, port = port,
            password = str(m, "password") ?: return null, network = "tcp", security = "tls",
            sni = str(m, "sni"), fingerprint = str(m, "client-fingerprint", "fp") ?: "chrome",
            insecure = bool(m, "skip-cert-verify"),
        )
    }

    private fun naive(m: Map<String, Any?>): XrayProfile? {
        val host = hostOf(m) ?: return null
        val port = port(m) ?: return null
        return XrayProfile(
            remarks = nameOf(m, host), protocol = "naive", server = host, port = port,
            username = str(m, "username", "user"), password = str(m, "password"),
            network = if (bool(m, "quic")) "quic" else "tcp", security = "tls", sni = str(m, "sni"),
        )
    }

    private fun mieru(m: Map<String, Any?>): XrayProfile? {
        val host = hostOf(m) ?: return null
        val port = port(m) ?: return null
        return XrayProfile(
            remarks = nameOf(m, host), protocol = "mieru", server = host, port = port,
            username = str(m, "username", "user"), password = str(m, "password"),
            mieruTransport = str(m, "transport", "protocol"), network = "tcp",
        )
    }

    private fun masque(m: Map<String, Any?>): XrayProfile? {
        val host = hostOf(m) ?: return null
        val port = port(m) ?: 443
        return Masque.fromClash(str(m, "name"), host, port) { k -> str(m, k) }
    }

    private fun shadowTls(m: Map<String, Any?>): XrayProfile? {
        val host = hostOf(m) ?: return null
        val port = port(m) ?: return null
        val inner = map(m, "shadowsocks") ?: map(m, "ss") ?: emptyMap()
        return XrayProfile(
            remarks = nameOf(m, host), protocol = "shadowtls", server = host, port = port,
            password = str(m, "password") ?: return null,
            protoVersion = str(m, "version")?.toIntOrNull()?.coerceIn(1, 3) ?: 3,
            method = str(inner, "cipher", "method") ?: str(m, "cipher", "method"),
            innerPassword = str(inner, "password") ?: str(m, "ss-password", "ss_password"),
            network = "tcp", security = "tls",
            sni = str(m, "sni", "servername", "host"),
            fingerprint = str(m, "fingerprint", "fp") ?: "chrome",
            insecure = bool(m, "skip-cert-verify", "insecure"),
        )
    }
}
