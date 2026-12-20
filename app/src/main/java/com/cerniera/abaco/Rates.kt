package com.cerniera.abaco

import android.content.Context
import java.io.File
import java.math.BigDecimal
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import org.json.JSONArray
import org.json.JSONObject

/**
 * Currency rates from Frankfurter (api.frankfurter.dev: free, no key, reference rates from central
 * banks, the ECB among them, published once a working day). All quoted against GBP and kept on
 * the phone, so the converter works offline; refreshed when Abaco opens and the copy is over a day
 * old. Abaco's only use of the network.
 */
class Rates(private val c: Context) {
    data class Table(val date: String, val fetchedAt: Long, val rates: Map<String, BigDecimal>, val names: Map<String, String>,
                     /** Codes that aren't money: "metal" or "crypto". Null in a copy kept before 20 Dec 2026. */
                     val kinds: Map<String, String>?)

    private val prefs = c.getSharedPreferences("rates", Context.MODE_PRIVATE)

    fun table(): Table? = runCatching {
        val o = JSONObject(prefs.getString("table", null) ?: return null)
        val r = o.getJSONObject("rates"); val n = o.optJSONObject("names") ?: JSONObject()
        Table(o.getString("date"), o.getLong("at"),
            r.keys().asSequence().associateWith { BigDecimal(r.getString(it)) },
            n.keys().asSequence().associateWith { n.getString(it) },
            o.optJSONObject("kinds")?.let { k -> k.keys().asSequence().associateWith { k.getString(it) } })
    }.getOrNull()

    fun stale(t: Table? = table()): Boolean = t == null || t.kinds == null || System.currentTimeMillis() - t.fetchedAt > 24 * 3600_000L

    /** Fetches on a background thread; [done] runs on that thread with the new table or the error. */
    fun refresh(done: (Table?, String?) -> Unit) {
        Thread {
            try {
                val arr = JSONArray(get("https://api.frankfurter.dev/v2/rates?base=GBP"))
                val rates = linkedMapOf("GBP" to BigDecimal.ONE)
                var date = ""
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    date = o.optString("date", date)
                    rates[o.getString("quote")] = BigDecimal(o.get("rate").toString())
                }
                // Names come with the currency list; kept from the last copy if that call fails
                val list = runCatching {
                    val cs = JSONArray(get("https://api.frankfurter.dev/v2/currencies"))
                    (0 until cs.length()).map { cs.getJSONObject(it) }
                }.getOrNull()
                val last = if (list == null) table() else null
                val names = list?.associate { it.getString("iso_code") to it.optString("name") }?.filterValues { it.isNotEmpty() } ?: last?.names ?: emptyMap()
                val kinds = if (list == null) last?.kinds else list.associate { it.getString("iso_code") to it.optString("type", "currency") }.filterValues { it != "currency" }
                if (rates.size < 2) throw IllegalStateException("No rates came back")
                val t = Table(date, System.currentTimeMillis(), rates, names, kinds)
                save(t)
                done(t, null)
            } catch (e: Exception) {
                done(null, "Couldn't reach the rates")
            }
        }.start()
    }

    private fun save(t: Table) {
        val o = JSONObject()
            .put("date", t.date).put("at", t.fetchedAt)
            .put("rates", JSONObject().apply { t.rates.forEach { (k, v) -> put(k, v.toPlainString()) } })
            .put("names", JSONObject().apply { t.names.forEach { (k, v) -> put(k, v) } })
        t.kinds?.let { o.put("kinds", JSONObject().apply { it.forEach { (k, v) -> put(k, v) } }) }
        prefs.edit().putString("table", o.toString()).apply()
    }

    // ---- The past year ------------------------------------------------------------------------

    private val past = File(c.filesDir, "past")

    /** A currency's record against the pound as kept on the phone: "2026-12-18 202.19" a line. */
    private fun kept(code: String): Map<LocalDate, Double>? = runCatching {
        File(past, code).takeIf { it.exists() }?.readLines()?.associate { l -> l.split(' ').let { LocalDate.parse(it[0]) to it[1].toDouble() } }
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    private fun series(from: String, to: String, t: Table): Series? {
        val a = if (from == "GBP") null else kept(from) ?: return null
        val b = if (to == "GBP") null else kept(to) ?: return null
        val x = t.rates[from] ?: return null; val y = t.rates[to] ?: return null
        val now = runCatching { Point(LocalDate.parse(t.date), Money.convert(BigDecimal.ONE, x, y).toDouble()) }.getOrNull()
        return Series.cross(a, b, now)
    }

    /**
     * The pair's past year: what is kept comes back at once through [found], then fresh days are
     * fetched if a day's rates have come since. Only the two codes are sent, never an amount.
     * [found] and [failed] run on a background thread.
     */
    fun history(from: String, to: String, t: Table, found: (Series) -> Unit, failed: () -> Unit) {
        Thread {
            val had = runCatching { series(from, to, t) }.getOrNull()
            had?.let(found)
            val wanted = listOf(from, to).distinct().filter { it != "GBP" && File(past, "$it.for").let { f -> !f.exists() || f.readText() != t.date } || (it != "GBP" && !File(past, it).exists()) }
            if (wanted.isEmpty()) { if (had == null) failed(); return@Thread }
            try {
                // A week and more to spare, so a year ago falling on a holiday still has a rate before it
                val since = LocalDate.parse(t.date).minusYears(1).minusDays(12)
                val arr = JSONArray(get("https://api.frankfurter.dev/v2/rates?base=GBP&quotes=${wanted.joinToString(",")}&from=$since"))
                val by = HashMap<String, StringBuilder>()
                for (i in 0 until arr.length()) arr.getJSONObject(i).let { o ->
                    by.getOrPut(o.getString("quote")) { StringBuilder() }.append(o.getString("date")).append(' ').append(o.get("rate").toString()).append('\n')
                }
                past.mkdirs()
                wanted.forEach { code -> by[code]?.let { File(past, code).writeText(it.toString()); File(past, "$code.for").writeText(t.date) } }
                series(from, to, t)?.let(found) ?: failed()
            } catch (e: Exception) { failed() }
        }.start()
    }

    private fun get(url: String): String {
        val h = URL(url).openConnection() as HttpURLConnection
        h.connectTimeout = 8000; h.readTimeout = 10000
        h.setRequestProperty("Accept", "application/json")
        h.setRequestProperty("User-Agent", "Abaco (cerniera-studio)")
        try {
            if (h.responseCode != 200) throw IllegalStateException("HTTP ${h.responseCode}")
            return h.inputStream.bufferedReader().use { it.readText() }
        } finally { h.disconnect() }
    }

    companion object {
        /** Pounds, euros and dollars first, then those used lately, then the rest alphabetically. */
        val FIRST = listOf("GBP", "EUR", "USD")

        /** "3 Dec" from "2026-12-03". */
        fun shortDate(iso: String): String = runCatching {
            val (_, m, d) = iso.split("-")
            "${d.toInt()} ${listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")[m.toInt() - 1]}"
        }.getOrDefault(iso)
    }
}
