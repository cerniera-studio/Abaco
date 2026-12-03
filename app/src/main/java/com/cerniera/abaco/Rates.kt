package com.cerniera.abaco

import android.content.Context
import java.math.BigDecimal
import java.net.HttpURLConnection
import java.net.URL
import org.json.JSONArray
import org.json.JSONObject

/**
 * Currency rates from Frankfurter (api.frankfurter.dev: free, no key, reference rates from central
 * banks, the ECB among them, published once a working day). All quoted against GBP and kept on
 * the phone, so the converter works offline; refreshed when Abaco opens and the copy is over a day
 * old. Abaco's only use of the network.
 */
class Rates(private val c: Context) {
    data class Table(val date: String, val fetchedAt: Long, val rates: Map<String, BigDecimal>, val names: Map<String, String>)

    private val prefs = c.getSharedPreferences("rates", Context.MODE_PRIVATE)

    fun table(): Table? = runCatching {
        val o = JSONObject(prefs.getString("table", null) ?: return null)
        val r = o.getJSONObject("rates"); val n = o.optJSONObject("names") ?: JSONObject()
        Table(o.getString("date"), o.getLong("at"),
            r.keys().asSequence().associateWith { BigDecimal(r.getString(it)) },
            n.keys().asSequence().associateWith { n.getString(it) })
    }.getOrNull()

    fun stale(t: Table? = table()): Boolean = t == null || System.currentTimeMillis() - t.fetchedAt > 24 * 3600_000L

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
                val names = runCatching {
                    val cs = JSONArray(get("https://api.frankfurter.dev/v2/currencies"))
                    (0 until cs.length()).map { cs.getJSONObject(it) }
                        .filter { it.optString("type", "currency") == "currency" }
                        .associate { it.getString("iso_code") to it.getString("name") }
                }.getOrNull() ?: table()?.names ?: emptyMap()
                if (rates.size < 2) throw IllegalStateException("No rates came back")
                val t = Table(date, System.currentTimeMillis(), rates, names)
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
        prefs.edit().putString("table", o.toString()).apply()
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
