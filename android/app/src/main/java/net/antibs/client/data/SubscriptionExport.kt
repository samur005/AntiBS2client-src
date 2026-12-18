package net.antibs.client.data

import kotlinx.serialization.json.*

/** Export only data the user entered or a provider explicitly marked as shareable. */
internal object SubscriptionExport {
    private val marker = Regex("""^\s*(?:#|//)\s*hide-settings\s*[:=]\s*(.*?)\s*$""", RegexOption.IGNORE_CASE)
    private val json = Json { prettyPrint = true }

    fun providerAllows(header: String?, body: String): Boolean {
        val sources = listOfNotNull(body, LinkParser.b64Decode(body.trim()))
        val values = listOfNotNull(header) + sources.flatMap { text ->
            text.lineSequence().mapNotNull { marker.matchEntire(it)?.groupValues?.get(1) }.toList()
        }
        // Unknown/contradictory policy is not permission. Never attempt to decode encrypted Happ links.
        return values.isNotEmpty() && values.all { it.trim().lowercase() in setOf("false", "0") }
    }

    fun allowed(sub: Subscription): Boolean =
        sub.id == ProtocolSupport.MANUAL_SUB_ID && sub.kind == "manual" ||
            sub.exportAllowed && sub.lastError.isBlank() && !sub.url.startsWith("happ://crypto", ignoreCase = true)

    fun fileName(title: String): String {
        val safe = title.map { if (it.isLetterOrDigit() || it in " _-") it else '_' }
            .joinToString("").trim(' ', '_').take(50).trimEnd()
        return "${safe.ifBlank { "AntiBS2client" }}-profiles.json"
    }

    fun build(sub: Subscription, servers: List<ServerEntry>): String? {
        if (!allowed(sub)) return null
        val profiles = servers.filter { it.subscriptionId == sub.id }
        if (profiles.isEmpty()) return null
        val root = buildJsonObject {
            put("format", "antibs2client-subscription")
            put("version", 1)
            put("name", sub.title.ifBlank { "AntiBS2client" })
            putJsonArray("profiles") {
                profiles.forEach { entry ->
                    add(buildJsonObject {
                        put("name", entry.name)
                        put("engine", entry.engine.name)
                        entry.xray?.let { xray ->
                            val config = xray.customJson?.let { runCatching { json.parseToJsonElement(it) }.getOrNull() }
                            if (config != null) put("config", config)
                            else put("profile", json.encodeToJsonElement(XrayProfile.serializer(), xray))
                        }
                        entry.qwdtt?.let { put("profile", json.encodeToJsonElement(QwdttProfile.serializer(), it)) }
                    })
                }
            }
        }
        return json.encodeToString(JsonObject.serializer(), root)
    }
}
