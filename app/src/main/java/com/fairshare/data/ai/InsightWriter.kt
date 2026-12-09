package com.fairshare.data.ai

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import kotlin.math.roundToLong

/**
 * Writes the weekly spending summary from a [Digest] with a free model (docs/ai.md): a headline for the
 * notification, a few sentences and 2–4 tips on where to save. The numbers come from the digest; a tip quoting an
 * amount larger than any in it is dropped as made up, and a saving larger than the week's spending is left out.
 */
class InsightWriter(private val ai: AiClient, private val models: List<String>) {

    /** [saving]: estimated saving per week in grosze, null when the model gave none (or an impossible one). */
    data class Tip(val text: String, val saving: Long?)

    class Written(val title: String, val summary: String, val tips: List<Tip>, val model: String)

    suspend fun write(digest: Digest): Written {
        val answer = ai.generate(
            purpose = PURPOSE,
            models = models,
            system = SYSTEM,
            prompt = digest.toPrompt(),
            json = true,
            timeoutMs = 50_000,
            temperature = 0.4,
        )
        val json = try {
            JSONObject(AiClient.jsonPart(answer.text, '{', '}') ?: "")
        } catch (e: JSONException) {
            throw AiClient.AiUnavailable("${answer.model}: odpowiedź nie jest JSON-em")
        }
        val title = json.optString("tytul").trim().take(100)
        val summary = json.optString("podsumowanie").trim().take(600)
        if (title.isEmpty() || summary.isEmpty()) throw AiClient.AiUnavailable("${answer.model}: brak tytułu albo podsumowania")
        val tips = mutableListOf<Tip>()
        val array = json.optJSONArray("porady") ?: JSONArray()
        for (i in 0 until array.length()) {
            val tip = array.optJSONObject(i) ?: continue
            val saving = if (tip.isNull("oszczednosc_zl")) null else tip.optDouble("oszczednosc_zl").takeIf { !it.isNaN() }
            acceptTip(tip.optString("tekst"), saving, digest.largestAmount, digest.total)?.let { tips += it }
            if (tips.size == 4) break
        }
        return Written(title, summary, tips, answer.model)
    }

    companion object {
        const val PURPOSE = "insights"

        /** A tip checked against the digest; null when it is empty, too long or quotes an amount not in the data. */
        fun acceptTip(text: String, savingZl: Double?, largestAmount: Long, weekTotal: Long): Tip? {
            val clean = text.trim().replace(Regex("\\s+"), " ")
            if (clean.isEmpty() || clean.length > 300) return null
            if (amountsIn(clean).any { it > largestAmount + 100 }) return null
            val saving = savingZl?.let { (it * 100).roundToLong() }?.takeIf { it in 1..weekTotal }
            return Tip(clean, saving)
        }

        /** Amounts written as "12 zł", "12,50 zł" or "1 234,50 zł" (also with PLN), in grosze. */
        fun amountsIn(text: String): List<Long> =
            Regex("(\\d[\\d \\u00A0]*(?:[.,]\\d{1,2})?)\\s*(?:zł|PLN)").findAll(text).mapNotNull { match ->
                match.groupValues[1].replace(" ", "").replace(" ", "").replace(',', '.')
                    .toBigDecimalOrNull()?.movePointRight(2)?.toLong()
            }.toList()

        private val SYSTEM = """
            Jesteś asystentem w aplikacji do dzielenia wydatków ze znajomymi. Dostajesz zestawienie wydatków użytkownika
            z ostatnich 7 dni, już policzone. Napisz po polsku, w drugiej osobie, życzliwie i bez moralizowania:
            - "tytul": jedno krótkie zdanie (do 70 znaków) z najważniejszą obserwacją, do powiadomienia;
            - "podsumowanie": 2–3 zdania o tym tygodniu: ile wydał, co wzrosło lub spadło względem poprzedniego tygodnia,
              jak idzie miesięczny budżet (jeśli jest);
            - "porady": 2–4 konkretne porady, na czym może zaoszczędzić w następnym tygodniu, każda oparta na liczbach
              z zestawienia; "oszczednosc_zl" to realna oszczędność na tydzień w złotych (liczba) albo null.
            Zasady: używaj tylko kwot i pozycji z zestawienia, niczego nie dopisuj; nie porównuj cen między sklepami;
            nie oceniaj znajomych ani grup; jeśli wydatki spadły, pochwal. Odpowiedz wyłącznie JSON-em:
            {"tytul": "...", "podsumowanie": "...", "porady": [{"tekst": "...", "oszczednosc_zl": 20}]}
        """.trimIndent()
    }
}
