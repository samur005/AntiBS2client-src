package net.antibs.client.engine

/**
 * Global qWDTT connection options (Settings → Ядра и протоколы → qWDTT).
 * Defaults match SpaceNeuroX/proxy-turn-vk-android: VK Teams anonymous guest,
 * video call mask, Yandex DoH.
 */
object QwdttOptions {
    /** Section title in Ядра и протоколы (was «qWDTT (VK TURN)»; MAX is a connection service since the service split). */
    const val SECTION_TITLE = "qWDTT (VK / MAX TURN)"

    const val AUTH_TEAMS = "teams"
    const val AUTH_ACCOUNT = "account"
    const val AUTH_MAX = "max"
    const val TEAMS_PLACEHOLDER = "vkteams"
    /** Go client placeholder link for MAX mode (native/qwdtt-client: maxLinkPlaceholder). */
    const val MAX_PLACEHOLDER = "maxcall"

    val authChoices = listOf(
        AUTH_TEAMS to "VK Teams",
        AUTH_ACCOUNT to "VK аккаунт",
        AUTH_MAX to "MAX",
    )

    /** «Сервис для подключения». */
    const val SERVICE_VK = "vk"
    const val SERVICE_MAX = "max"
    val serviceChoices = listOf(SERVICE_VK to "VK", SERVICE_MAX to "MAX")

    /** VK «Режим авторизации» choices (shown only for service VK). */
    val vkAuthChoices = listOf(
        AUTH_TEAMS to "VK Teams",
        AUTH_ACCOUNT to "VK аккаунт",
    )

    /** 2.3.10 saved qwdttAuth = max → service MAX; teams / account (and anything else) → service VK. */
    fun serviceOf(auth: String?): String = if (normalizeAuth(auth) == AUTH_MAX) SERVICE_MAX else SERVICE_VK

    /**
     * Backup import, old and new formats. The new field [qwdttService] wins when present; an old backup (no
     * qwdttService) uses qwdttAuth as is. Inconsistent new backups (service=vk but auth=max) fall back to VK Teams.
     */
    fun resolveBackupAuth(auth: String?, service: String?, rememberedVk: String? = null): String {
        val a = normalizeAuth(auth)
        return when (service?.trim()?.lowercase()) {
            SERVICE_MAX -> AUTH_MAX
            SERVICE_VK -> if (a == AUTH_MAX) vkAuthOf(AUTH_MAX, rememberedVk) else a
            else -> a
        }
    }

    fun serviceLabel(auth: String?): String = if (serviceOf(auth) == SERVICE_MAX) "MAX" else "VK"

    /** VK sub-mode shown in «Режим авторизации»: current auth if it is a VK one, else the remembered one. */
    fun vkAuthOf(auth: String?, rememberedVk: String?): String {
        val a = normalizeAuth(auth)
        if (a != AUTH_MAX) return a
        val r = normalizeAuth(rememberedVk)
        return if (r == AUTH_MAX) AUTH_TEAMS else r
    }

    /**
     * New effective auth after picking a service. VK restores the remembered VK mode (teams by default);
     * MAX → max. [rememberedVk] is updated only by choosing a VK auth mode.
     */
    fun authForService(service: String?, rememberedVk: String?): String =
        if (service?.trim()?.lowercase() == SERVICE_MAX) AUTH_MAX else vkAuthOf(AUTH_MAX, rememberedVk)

    /** Label of the VK «Режим авторизации» (never "MAX"). */
    fun vkAuthLabel(auth: String?, rememberedVk: String?): String =
        if (vkAuthOf(auth, rememberedVk) == AUTH_ACCOUNT) "VK аккаунт" else "VK Teams"

    fun vkAuthHint(auth: String?, rememberedVk: String?): String =
        if (vkAuthOf(auth, rememberedVk) == AUTH_ACCOUNT) "Вход через привязанный аккаунт VK"
        else "Анонимный гость VK Teams: ссылка на звонок и вход в VK не нужны"

    fun serviceHint(auth: String?): String = if (serviceOf(auth) == SERVICE_MAX) {
        "TURN через свой аккаунт MAX: вход в приложении, VK-хеши не нужны"
    } else {
        "TURN через VK (VK Teams анонимно или аккаунт VK)"
    }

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
        AUTH_MAX -> AUTH_MAX
        else -> AUTH_TEAMS
    }

    fun authLabel(raw: String?): String = authChoices.firstOrNull { it.first == normalizeAuth(raw) }?.second ?: "VK Teams"

    fun authHint(raw: String?): String = when (normalizeAuth(raw)) {
        AUTH_ACCOUNT -> "Вход через привязанный аккаунт VK"
        AUTH_MAX -> "TURN через свой аккаунт MAX: вход в приложении, хеши звонков не нужны"
        else -> "Анонимный гость VK Teams: ссылка на звонок и вход в VK не нужны"
    }

    /** Modes where the app creates the call itself (no VK call hashes needed). */
    fun selfCall(raw: String?): Boolean = normalizeAuth(raw).let { it == AUTH_TEAMS || it == AUTH_MAX }

    /** Placeholder link passed as `-vk` for self-call modes, or null when real hashes are used. */
    fun placeholder(raw: String?): String? = when (normalizeAuth(raw)) {
        AUTH_TEAMS -> TEAMS_PLACEHOLDER
        AUTH_MAX -> MAX_PLACEHOLDER
        else -> null
    }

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
        return if (selfCall(auth)) {
            val rounded = (chosen.coerceIn(9, 54) / 9) * 9
            if (rounded < 9) 9 else rounded
        } else chosen.coerceIn(1, 162)
    }
}
