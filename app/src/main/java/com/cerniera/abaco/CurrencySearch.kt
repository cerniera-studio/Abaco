package com.cerniera.abaco

import java.text.Normalizer
import java.util.Currency
import java.util.Locale

/**
 * Finding a currency by what people call it: its code (JMD), its name (Jamaican Dollar), the
 * country that spends it (Germany finds the euro) or its everyday name or sign (quid, £).
 */
class CurrencySearch(codes: Collection<String>, private val names: Map<String, String>) {
    /** [via] is the country that matched, when nothing in the code or name says why it's here. */
    data class Hit(val code: String, val via: String? = null)

    private class Entry(val code: String, val name: String, val countries: List<Pair<String, String>>, val also: String)

    private val entries: List<Entry> = codes.map { code ->
        Entry(code, fold(names[code] ?: ""), COUNTRIES[code].orEmpty(), ALSO[code].orEmpty())
    }

    /** Best first; every word typed must match. Codes lead, then names, then countries. */
    fun find(query: String): List<Hit> {
        val q = fold(query)
        if (q.isEmpty()) return emptyList()
        return entries.mapNotNull { e ->
            val country = e.countries.firstOrNull { starts(it.second, q) }
            val score = when {
                e.code.lowercase() == q -> 0
                e.also.split(' ').contains(q) -> 1
                e.code.lowercase().startsWith(q) -> 2
                starts(e.name, q) -> 3
                country != null -> 4
                starts(e.also, q) -> 5
                q.length >= 3 && e.name.contains(q) -> 6
                else -> return@mapNotNull null
            }
            Triple(score, e, if (score == 4) country?.first else null)
        }.sortedWith(compareBy({ it.first }, { it.second.code })).map { Hit(it.second.code, it.third) }
    }

    companion object {
        /** Each word of [q] begins some word of [text]. */
        private fun starts(text: String, q: String): Boolean {
            val words = text.split(' ')
            return q.split(' ').all { w -> words.any { it.startsWith(w) } }
        }

        /** Lower case, accents dropped, punctuation to spaces: São Tomé is found by "sao tome". */
        fun fold(s: String): String = Normalizer.normalize(s, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "").lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}\\p{Sc}]+"), " ").trim()

        /** Every country by the currency it spends today, from the phone's own tables. */
        private val COUNTRIES: Map<String, List<Pair<String, String>>> by lazy {
            Locale.getISOCountries().mapNotNull { cc ->
                val l = Locale("", cc)
                val code = runCatching { Currency.getInstance(l)?.currencyCode }.getOrNull() ?: return@mapNotNull null
                val name = l.getDisplayCountry(Locale.UK)
                code to (name to fold(name))
            }.groupBy({ it.first }, { it.second }).mapValues { (_, v) -> v.sortedBy { it.first } }
        }

        /** Everyday names and signs the official lists leave out. */
        private val ALSO = mapOf(
            "GBP" to "uk britain england scotland wales sterling quid £",
            "EUR" to "eurozone €",
            "USD" to "us usa america buck $",
            "JPY" to "¥", "CNY" to "yuan renminbi rmb ¥", "CNH" to "yuan renminbi offshore",
            "INR" to "₹", "KRW" to "₩", "NGN" to "₦", "TRY" to "turkey ₺", "ILS" to "₪", "VND" to "₫", "PHP" to "₱", "UAH" to "₴", "RUB" to "₽",
            "AED" to "uae dubai abu dhabi", "CHF" to "swiss", "CZK" to "czech",
            "XAU" to "gold", "XAG" to "silver", "XPT" to "platinum", "XPD" to "palladium",
        )
    }
}
