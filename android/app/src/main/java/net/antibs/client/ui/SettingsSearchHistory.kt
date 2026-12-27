package net.antibs.client.ui

internal fun settingsSearchNorm(s: String): String =
    s.lowercase()
        .replace('ё', 'е')
        .replace('‑', '-')
        .replace('-', ' ')
        .replace(Regex("\\s+"), " ")
        .trim()

/** Recent completed settings searches, newest first. Shared normalization matches the search catalog. */
internal object SettingsSearchHistory {
    private const val LIMIT = 10

    private fun clean(query: String): String = query.replace(Regex("\\s+"), " ").trim()

    private fun normalize(queries: Sequence<String>): List<String> = queries
        .map(::clean)
        .filter { settingsSearchNorm(it).isNotEmpty() }
        .distinctBy(::settingsSearchNorm)
        .take(LIMIT)
        .toList()

    fun record(history: List<String>, query: String): List<String> =
        normalize(sequenceOf(query) + history.asSequence())

    fun remove(history: List<String>, query: String): List<String> =
        history.filterNot { settingsSearchNorm(it) == settingsSearchNorm(query) }

    /** Single-line queries are stored together so their order survives process death/restart. */
    fun encode(history: List<String>): String = normalize(history.asSequence()).joinToString("\n")

    fun decode(encoded: String?): List<String> = normalize(encoded.orEmpty().lineSequence())
}
