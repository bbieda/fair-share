package com.fairshare.data.model

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Money helpers. Amounts are Long grosze (1 zł = 100 gr): stored, typed and split in złoty. The currency chosen in
 * Profil only changes how amounts are shown ([format]), converted at the NBP rate ([com.fairshare.data.ExchangeRates]).
 */
object Money {
    private const val NBSP = ' '

    /**
     * The currency amounts are shown in and its rate (złoty for one unit, null = not known yet: then złoty are
     * shown). Set together by [showIn]. Compose state, so every screen redraws when they change.
     */
    var currencyCode: String by mutableStateOf("PLN")
        private set
    var rate: Double? by mutableStateOf(null)
        private set

    /** Day of the NBP table [rate] comes from (yyyy-mm-dd). */
    var rateDate: String? by mutableStateOf(null)
        private set

    fun showIn(currency: String, rate: Double?, rateDate: String?) {
        // rate first: a frame with the new currency and the old rate would show wrong amounts
        this.rate = rate?.takeIf { it > 0 && currency != "PLN" }
        this.rateDate = rateDate
        currencyCode = currency
    }

    /** True when amounts are shown converted to another currency. */
    val converted: Boolean get() = currencyCode != "PLN" && rate != null

    /**
     * Parses user input like "12", "12,5", "12.50", "1 234,99" into grosze.
     * Returns null for empty, malformed, zero or negative input.
     */
    fun parse(input: String): Long? {
        val normalized = input.trim()
            .replace(" ", "")
            .replace(NBSP.toString(), "")
            .replace(',', '.')
        if (normalized.isEmpty()) return null
        val value = normalized.toBigDecimalOrNull() ?: return null
        if (value.signum() <= 0 || value.scale() > 2) return null
        return value.setScale(2, RoundingMode.UNNECESSARY).movePointRight(2).longValueExact()
    }

    /**
     * For showing: 123456 -> "1 234,56 zł", or converted to the chosen currency, e.g. "293,12 €" (non-breaking
     * spaces). Sign is kept for negatives.
     */
    fun format(grosze: Long, withCurrency: Boolean = true): String {
        val rate = rate
        if (!converted || rate == null) return formatPln(grosze, withCurrency)
        val cents = BigDecimal.valueOf(grosze).divide(BigDecimal.valueOf(rate), 0, RoundingMode.HALF_UP).toLong()
        return text(cents, if (withCurrency) symbol(currencyCode) else null)
    }

    /**
     * Always in złoty, as stored: where amounts are typed (the expense form, its items, the repayment amount) and
     * text that goes to the others (activity entries).
     */
    fun formatPln(grosze: Long, withCurrency: Boolean = true): String = text(grosze, if (withCurrency) "zł" else null)

    /** Złoty for an amount typed in the chosen currency ([minor]: cents); null when no rate is known. */
    fun toPln(minor: Long): Long? {
        val rate = rate?.takeIf { converted } ?: return null
        return BigDecimal.valueOf(minor).multiply(BigDecimal.valueOf(rate)).setScale(0, RoundingMode.HALF_UP).toLong()
    }

    private fun text(minor: Long, symbol: String?): String {
        val abs = BigDecimal.valueOf(minor).abs().movePointLeft(2).setScale(2)
        val (whole, fraction) = abs.toPlainString().split('.')
        val grouped = whole.reversed().chunked(3).joinToString(NBSP.toString()).reversed()
        val sign = if (minor < 0) "-" else ""
        val text = "$sign$grouped,$fraction"
        return if (symbol != null) "$text$NBSP$symbol" else text
    }

    fun symbol(currency: String): String = when (currency.uppercase()) {
        "EUR" -> "€"
        "USD" -> "$"
        "GBP" -> "£"
        "CZK" -> "Kč"
        else -> "zł"
    }

    /** Plain "12,50" for amount fields. */
    fun formatInput(grosze: Long): String =
        BigDecimal.valueOf(grosze).abs().movePointLeft(2).setScale(2).toPlainString().replace('.', ',')

    /**
     * Splits [total] into [parts] shares that differ by at most 1 gr and always sum to [total].
     * The first shares get the leftover grosze: 100 / 3 -> [34, 33, 33].
     */
    fun splitEqually(total: Long, parts: Int): List<Long> {
        require(parts > 0) { "parts must be > 0" }
        require(total >= 0) { "total must be >= 0" }
        val base = total / parts
        val remainder = (total % parts).toInt()
        return List(parts) { index -> if (index < remainder) base + 1 else base }
    }
}
