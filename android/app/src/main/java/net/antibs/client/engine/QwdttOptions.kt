package net.antibs.client.engine

/**
 * Global qWDTT connection options (Settings → Ядра и протоколы → qWDTT).
 * Defaults match SpaceNeuroX/proxy-turn-vk-android: VK Teams anonymous guest,
 * video call mask, Yandex DoH.
 */
object QwdttOptions {
    const val AUTH_TEAMS = "teams"
    const val AUTH_ACCOUNT = "account"
    const val TEAMS_PLACEHOLDER = "vkteams"

    val authChoices = listOf(
        AUTH_TEAMS to "VK Teams",
        AUTH_ACCOUNT to "VK аккаунт",
    )

    val callChoices = listOf(
        "audio" to "Голос",
        "video" to "Видео",
    )

    /** Preset id stored in AppState.qwdttDns → label. */
    val dnsChoices = listOf(
        "doh-yandex" to "Яндекс DoH",
        "yandex" to "Яндекс",
        "doh-cloudflare" to "Cloudflare DoH",
        "cloudflare" to "Cloudflare",
        "doh-google" to "Google DoH",
        "google" to "Google",
        "doh-adguard" to "AdGuard DoH",
        "adguard" to "AdGuard",
        "doh-quad9" to "Quad9 DoH",
        "quad9" to "Quad9",
        "custom" to "Свой DNS",
        "doh-custom" to "Свой DoH",
    )

    val workerChoices = listOf(9, 18, 27, 36, 45, 54)

    fun normalizeAuth(raw: String?): String = when (raw?.trim()?.lowercase()) {
        AUTH_ACCOUNT -> AUTH_ACCOUNT
        else -> AUTH_TEAMS
    }

    fun authLabel(raw: String?): String = authChoices.firstOrNull { it.first == normalizeAuth(raw) }?.second ?: "VK Teams"

    fun normalizeCall(raw: String?): String = if (raw?.trim()?.equals("audio", true) == true) "audio" else "video"

    fun callLabel(raw: String?): String = if (normalizeCall(raw) == "audio") "Голос" else "Видео"

    fun callHint(raw: String?): String = if (normalizeCall(raw) == "audio") {
        "Трафик выглядит как голосовой звонок VK (OPUS)."
    } else {
        "Трафик выглядит как видеозвонок VK (H.264)."
    }

    fun dnsLabel(preset: String, custom: String = ""): String {
        val base = dnsChoices.firstOrNull { it.first == preset }?.second
        if (base != null && preset != "custom" && preset != "doh-custom") return base
        if ((preset == "custom" || preset == "doh-custom") && custom.isNotBlank()) return "$base: $custom"
        return base ?: preset.ifBlank { "Яндекс DoH" }
    }

    /** Value for the Go client `-go-dns`. */
    fun goDnsArg(preset: String, custom: String = ""): String {
        val c = custom.trim()
        return when (preset.trim().lowercase()) {
            "doh-adguard" -> "doh:https://dns.adguard-dns.com/dns-query"
            "adguard" -> "custom:94.140.14.14,94.140.15.15"
            "doh-quad9" -> "doh:https://dns.quad9.net/dns-query"
            "quad9" -> "custom:9.9.9.9,149.112.112.112"
            "custom" -> if (c.isEmpty()) "yandex" else if (c.startsWith("custom:")) c else "custom:$c"
            "doh-custom" -> if (c.isEmpty()) "doh-yandex" else if (c.startsWith("doh:")) c else "doh:$c"
            "" -> "doh-yandex"
            else -> preset.trim()
        }
    }

    /**
     * Streams passed as `-n`.
     * A profile/link workers value other than the historical default 9 is kept (links stay authoritative).
     * Otherwise the global «Потоки» setting is used.
     */
    fun effectiveWorkers(profileWorkers: Int, globalWorkers: Int, auth: String): Int {
        val chosen = if (profileWorkers > 0 && profileWorkers != 9) profileWorkers else globalWorkers.coerceAtLeast(1)
        return if (normalizeAuth(auth) == AUTH_TEAMS) {
            val rounded = (chosen.coerceIn(9, 54) / 9) * 9
            if (rounded < 9) 9 else rounded
        } else chosen.coerceIn(1, 162)
    }
}
