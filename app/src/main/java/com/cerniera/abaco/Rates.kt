package com.cerniera.abaco

import android.content.Context
import java.io.File
import java.math.BigDecimal
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.util.concurrent.Executors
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
            r.keys().asSequence().mapNotNull { k -> usable(r.getString(k))?.let { k to it } }.toMap(),
            n.keys().asSequence().associateWith { n.getString(it) },
            o.optJSONObject("kinds")?.let { k -> k.keys().asSequence().associateWith { k.getString(it) } })
    }.getOrNull()

    /** Over a day old; or, while the list of names and kinds is missing, over an hour (not on every opening). */
    fun stale(t: Table? = table()): Boolean {
        if (t == null) return true
        val age = System.currentTimeMillis() - t.fetchedAt
        return age > 24 * 3600_000L || (t.kinds == null && age > 3600_000L)
    }

    /** Fetches on a background thread; [done] runs on that thread with the new table or the error. */
    fun refresh(done: (Table?, String?) -> Unit) {
        work.execute {
            try {
                val arr = JSONArray(get("https://api.frankfurter.dev/v2/rates?base=GBP"))
                val rates = linkedMapOf("GBP" to BigDecimal.ONE)
                var date = ""
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    date = o.optString("date", date)
                    val quote = o.getString("quote").takeIf { isCode(it) } ?: continue
                    // A rate of 0 or below, or one that isn't a number, is left out: it can't be divided by
                    rates[quote] = usable(o.get("rate").toString()) ?: continue
                }
                // Names come with the currency list; kept from the last copy if that call fails
                val list = runCatching {
                    val cs = JSONArray(get("https://api.frankfurter.dev/v2/currencies"))
                    (0 until cs.length()).map { cs.getJSONObject(it) }.filter { isCode(it.optString("iso_code")) }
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
        }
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
    private fun kept(code: String): Map<LocalDate, Double>? = if (!isCode(code)) null else runCatching {
        File(past, code).takeIf { it.exists() }?.readLines()?.associate { l -> l.split(' ').let { LocalDate.parse(it[0]) to it[1].toDouble() } }
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    private fun series(from: String, to: String, t: Table): Series? {
        val a = if (from == "GBP") null else kept(from) ?: return null
        val b = if (to == "GBP") null else kept(to) ?: return null
        val x = t.rates[from] ?: return null; val y = t.rates[to] ?: return null
        val now = runCatching { Point(LocalDate.parse(t.date), Money.convert(BigDecimal.ONE, x, y)!!.toDouble()) }.getOrNull()
        return Series.cross(a, b, now)
    }

    /**
     * The pair's past year: what is kept comes back at once through [found], then fresh days are
     * fetched if a day's rates have come since. Only the two codes are sent, never an amount.
     * [found] and [failed] run on a background thread.
     */
    fun history(from: String, to: String, t: Table, found: (Series) -> Unit, failed: () -> Unit) {
        if (!isCode(from) || !isCode(to)) { failed(); return }
        work.execute {
            val had = runCatching { series(from, to, t) }.getOrNull()
            had?.let(found)
            try {
                val wanted = listOf(from, to).distinct().filter { it != "GBP" && File(past, "$it.for").let { f -> !f.exists() || runCatching { f.readText() }.getOrNull() != t.date } || (it != "GBP" && !File(past, it).exists()) }
                if (wanted.isEmpty()) { if (had == null) failed(); return@execute }
                // A week and more to spare, so a year ago falling on a holiday still has a rate before it
                val since = LocalDate.parse(t.date).minusYears(1).minusDays(12)
                val arr = JSONArray(get("https://api.frankfurter.dev/v2/rates?base=GBP&quotes=${wanted.joinToString(",")}&from=$since"))
                val by = HashMap<String, StringBuilder>()
                for (i in 0 until arr.length()) arr.getJSONObject(i).let { o ->
                    by.getOrPut(o.getString("quote")) { StringBuilder() }.append(o.getString("date")).append(' ').append(o.get("rate").toString()).append('\n')
                }
                past.mkdirs()
                wanted.forEach { code -> by[code]?.let { write(File(past, code), it.toString()); write(File(past, "$code.for"), t.date) } }
                series(from, to, t)?.let(found) ?: failed()
            } catch (e: Exception) { failed() }
        }
    }

    /** Written whole or not at all: a half-written year can't be read back after a crash or a kill. */
    private fun write(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".part")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) { f.delete(); if (!tmp.renameTo(f)) { tmp.delete(); throw IllegalStateException("Couldn't keep ${f.name}") } }
    }

    private fun get(url: String): String {
        val u = URL(url)
        require(u.protocol == "https" && u.host == HOST) { "Only $HOST" }
        val h = u.openConnection() as HttpURLConnection
        h.instanceFollowRedirects = false
        h.connectTimeout = 8000; h.readTimeout = 10000
        h.setRequestProperty("Accept", "application/json")
        h.setRequestProperty("User-Agent", "Abaco (cerniera-studio)")
        try {
            if (h.responseCode != 200) throw IllegalStateException("HTTP ${h.responseCode}")
            // A day's rates are a few KB and a year of two currencies under 30 KB; anything far bigger isn't Frankfurter's
            val bytes = h.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(16 * 1024)
                while (true) { val n = input.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > MAX_BYTES) throw IllegalStateException("Too large") }
                out.toByteArray()
            }
            return String(bytes, Charsets.UTF_8)
        } finally { h.disconnect() }
    }

    companion object {
        private const val HOST = "api.frankfurter.dev"
        private const val MAX_BYTES = 2 * 1024 * 1024

        /** One fetch at a time, so two lookups of the same currency never write its file at once. */
        private val work = Executors.newSingleThreadExecutor { r -> Thread(r, "abaco-rates").apply { isDaemon = true } }

        /** A currency, metal or coin code as Frankfurter writes them (GBP, XAU, AAVE): also a file name, so nothing else passes. */
        fun isCode(s: String): Boolean = Regex("^[A-Z0-9]{3,5}$").matches(s)

        /** A rate that can be used: a number above 0. */
        fun usable(s: String): BigDecimal? = runCatching { BigDecimal(s) }.getOrNull()?.takeIf { it.signum() > 0 }

        /** Pounds, euros and dollars first, then those used lately, then the rest alphabetically. */
        val FIRST = listOf("GBP", "EUR", "USD")

        /** "3 Dec" from "2026-12-03"; "3 Dec 2025" once it's from another year, so an old copy can't pass for today's. */
        fun shortDate(iso: String, thisYear: Int = LocalDate.now().year): String = runCatching {
            val (y, m, d) = iso.split("-")
            "${d.toInt()} ${listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")[m.toInt() - 1]}" + if (y.toInt() != thisYear) " $y" else ""
        }.getOrDefault(iso)
    }
}
