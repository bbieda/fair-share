package com.fairshare.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Average exchange rates of the National Bank of Poland (NBP, table A), for showing amounts in another currency
 * (Profil → Waluta). Amounts stay stored in złoty, so the groups' balances are the same for everybody; only what
 * this phone shows is converted. One rate per currency is kept and downloaded again when it is older than
 * [MAX_AGE_MS] (NBP publishes once per working day); offline, the stored one is used.
 */
class ExchangeRates(context: Context) {
    /** [mid]: złoty for one unit of [code]; [date]: the day of the NBP table (yyyy-mm-dd). */
    data class Rate(val code: String, val mid: Double, val date: String)

    private val prefs = context.getSharedPreferences("fairshare_rates", Context.MODE_PRIVATE)

    fun cached(code: String): Rate? {
        val stored = prefs.getString(code, null)?.split('|') ?: return null
        val mid = stored.getOrNull(0)?.toDoubleOrNull() ?: return null
        return Rate(code, mid, stored.getOrNull(1).orEmpty())
    }

    /** The rate for [code]: downloaded when the stored one is old, the stored one when offline, null without both. */
    suspend fun get(code: String): Rate? {
        val stored = cached(code)
        if (stored != null && System.currentTimeMillis() - prefs.getLong("$code.at", 0L) < MAX_AGE_MS) return stored
        return try {
            download(code).also { rate ->
                prefs.edit()
                    .putString(code, "${rate.mid}|${rate.date}")
                    .putLong("$code.at", System.currentTimeMillis())
                    .apply()
            }
        } catch (e: IOException) {
            stored
        } catch (e: JSONException) {
            stored
        }
    }

    private suspend fun download(code: String): Rate = withContext(Dispatchers.IO) {
        val connection = URL("https://api.nbp.pl/api/exchangerates/rates/A/${code.lowercase()}/?format=json")
            .openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.setRequestProperty("Accept", "application/json")
            if (connection.responseCode != 200) throw IOException("NBP: HTTP ${connection.responseCode}")
            val rate = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                .getJSONArray("rates").getJSONObject(0)
            Rate(code, rate.getDouble("mid"), rate.getString("effectiveDate"))
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val MAX_AGE_MS = 12 * 60 * 60 * 1000L
    }
}
