package net.antibs.client.ui

import org.junit.Assert.*
import org.junit.Test

class SettingsSearchHistoryTest {
    @Test fun recordsOnlyTenNewestQueries() {
        var history = emptyList<String>()
        for (i in 1..13) history = SettingsSearchHistory.record(history, "query $i")
        assertEquals((13 downTo 4).map { "query $it" }, history)
    }

    @Test fun replayOrRepeatMovesQueryToFrontWithoutDuplicate() {
        val history = SettingsSearchHistory.record(listOf("пинг", "DNS", "Тема"), "dns")
        assertEquals(listOf("dns", "пинг", "Тема"), history)
        assertEquals(listOf("Тема", "dns", "пинг"), SettingsSearchHistory.record(history, "Тема"))
    }

    @Test fun normalizedDuplicatesAndWhitespaceAreHandled() {
        assertEquals(
            listOf("Wi‑Fi", "ещё"),
            SettingsSearchHistory.record(listOf("wi fi", "ещё"), "  Wi‑Fi  "),
        )
        assertEquals(
            listOf("ещё", "пинг"),
            SettingsSearchHistory.record(listOf("пинг", "еще"), "ещё"),
        )
        assertEquals(listOf("сеть DNS"), SettingsSearchHistory.record(emptyList(), " сеть\tDNS\n "))
    }

    @Test fun blankQueriesAreNotStored() {
        val history = listOf("DNS", "пинг")
        listOf("", " \t\n ", "---").forEach {
            assertEquals(history, SettingsSearchHistory.record(history, it))
        }
    }

    @Test fun removeAQueryDoesNotDeleteOtherEntries() {
        val history = listOf("DNS", "пинг", "тема")
        assertEquals(listOf("DNS", "тема"), SettingsSearchHistory.remove(history, "пинг"))
        assertEquals(history, SettingsSearchHistory.remove(history, "неизвестный"))
    }

    @Test fun persistenceKeepsHistoryOrderAndDeletion() {
        val history = listOf("DNS", "Wi‑Fi", "тема")
        val removed = SettingsSearchHistory.remove(history, "Wi-Fi")
        assertEquals(listOf("DNS", "тема"), SettingsSearchHistory.decode(SettingsSearchHistory.encode(removed)))
        assertEquals(emptyList<String>(), SettingsSearchHistory.decode(null))
        assertEquals(emptyList<String>(), SettingsSearchHistory.decode(""))
    }

    @Test fun decodeNormalizesOlderOrMalformedHistoryAndEnforcesLimit() {
        val old = ("  DNS \n\n dnS\n --- \n" + (1..15).joinToString("\n") { "q$it" })
        assertEquals(listOf("DNS") + (1..9).map { "q$it" }, SettingsSearchHistory.decode(old))
    }
}
