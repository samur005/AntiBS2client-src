package net.antibs.client.data

/** Collect and emit mKCP transport settings used by Xray (kcpSettings). */
object KcpSettings {
    val HEADER_TYPES = setOf("none", "srtp", "utp", "wechat-video", "dtls", "wireguard", "dns")

    fun fromQuery(q: Map<String, String>): Map<String, String>? {
        val out = LinkedHashMap<String, String>()
        fun put(dest: String, vararg keys: String) {
            val v = keys.firstNotNullOfOrNull { q[it] }?.trim()?.ifBlank { null } ?: return
            out[dest] = v
        }
        put("mtu", "mtu")
        put("tti", "tti")
        put("uplinkCapacity", "uplinkCapacity", "uplink", "up")
        put("downlinkCapacity", "downlinkCapacity", "downlink", "down")
        put("congestion", "congestion")
        put("readBufferSize", "readBufferSize", "readBuffer")
        put("writeBufferSize", "writeBufferSize", "writeBuffer")
        put("seed", "seed")
        put("header", "header", "headerType")
        return out.takeIf { it.isNotEmpty() }
    }

    fun header(type: String?): String? = type?.lowercase()?.takeIf { it in HEADER_TYPES }
}
