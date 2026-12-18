package net.antibs.client.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Supported Happ color-profile fields. Values are stored as ARGB, not executable configuration. */
@Serializable
data class SubscriptionColorProfile(
    val background: List<Int> = emptyList(),
    val button: Int? = null,
    val card: Int? = null,
) {
    companion object {
        private val hex = Regex("^#[0-9A-Fa-f]{6}([0-9A-Fa-f]{2})?$")

        private fun color(value: Any?): Int? {
            val text = (value as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
            if (!hex.matches(text)) return null
            val rgb = text.substring(1, 7).toInt(16)
            val alpha = if (text.length == 9) text.substring(7, 9).toInt(16) else 255
            return if (alpha == 0) null else (alpha shl 24) or rgb
        }

        fun parse(json: String?): SubscriptionColorProfile? {
            if (json.isNullOrBlank() || json.length > 8192) return null
            val obj = runCatching { Json.parseToJsonElement(json) as? JsonObject }.getOrNull() ?: return null
            val background = (obj["backgroundColors"] as? JsonArray)?.take(4)?.mapNotNull(::color).orEmpty()
            val button = color(obj["buttonColor"])
            val card = color(obj["subsHeaderColor"])
            if (background.isEmpty() && button == null && card == null) return null
            return SubscriptionColorProfile(background, button, card)
        }
    }
}
