package com.fairshare.data.ai

import android.util.Log
import com.fairshare.BuildConfig
import com.fairshare.data.db.ItemNameDao
import com.fairshare.data.db.ItemNameEntity
import com.fairshare.data.model.ItemCategory
import com.fairshare.data.model.Money
import com.fairshare.scanner.ScannedReceipt
import org.json.JSONArray
import org.json.JSONException

/**
 * Tidies the names of a scanned receipt's items and gives each a product category (docs/ai.md): "PomKoktajl 0,5kg"
 * becomes "Pomidory koktajlowe 0,5 kg" in "Warzywa i owoce". A small free model (Gemma 4) gets only the lines
 * of text, after the scan, so the scanner itself is not slower.
 *
 * Lines already in the dictionary ([ItemNameDao]) never go to the model again, and the user's own corrections
 * ([remember]) win over the model. The model only names: prices, the number and the order of the items never
 * change, and a line the model skipped or named strangely keeps the name read from the receipt.
 */
class ItemPolisher(
    private val ai: AiClient,
    private val names: ItemNameDao,
    private val models: List<String>,
) {
    data class Named(val name: String, val category: String?)

    /**
     * One entry per line of [lines] (name as read, price in grosze), in the same order; null where nothing better
     * is known. Throws [AiClient.AiUnavailable] when lines needed the model and none answered; the dictionary's
     * answers are lost then too, so the caller simply keeps the names read.
     */
    suspend fun polish(store: String?, lines: List<Pair<String, Long>>): List<Named?> {
        val storeKey = key(store.orEmpty())
        val result = MutableList<Named?>(lines.size) { null }
        val unknown = mutableListOf<Int>()
        lines.forEachIndexed { index, (raw, price) ->
            val known = names.get(storeKey, key(raw)) ?: names.getFromAnyStore(key(raw))
            result[index] = when {
                known != null -> Named(known.name, known.category)
                raw == ScannedReceipt.DEPOSIT_NAME -> Named(raw, ItemCategory.KAUCJA.name)
                else -> null
            }
            if (result[index] == null && price != 0L) unknown += index
        }
        Log.i(AiClient.TAG, "nazwy: ${lines.size} linii (sklep: $store), ze słownika ${lines.size - unknown.size}, do modelu ${unknown.size}")
        if (unknown.isEmpty() || models.isEmpty()) return result

        val answer = ai.generate(
            purpose = PURPOSE,
            models = models,
            system = SYSTEM,
            prompt = prompt(store, unknown.map { lines[it] }),
            json = true,
            timeoutMs = 20_000,
            temperature = 0.1,
        )
        parse(answer.text, unknown.size).forEachIndexed { i, named ->
            if (BuildConfig.DEBUG) Log.d(AiClient.TAG, "  '${lines[unknown[i]].first}' → ${named?.let { "'${it.name}' [${it.category}]" } ?: "bez zmian"}")
            named ?: return@forEachIndexed
            val index = unknown[i]
            result[index] = named
            val raw = key(lines[index].first)
            // the user may have corrected this line while the model was thinking: theirs stays
            if (names.get(storeKey, raw)?.fromUser != true) {
                names.upsert(ItemNameEntity(storeKey, raw, named.name, named.category, fromUser = false))
            }
        }
        return result
    }

    /** The user renamed a scanned line: from now on this store's line gets their name, never the model's. */
    suspend fun remember(store: String?, raw: String, name: String, category: String?) {
        names.upsert(ItemNameEntity(key(store.orEmpty()), key(raw), name, category, fromUser = true))
    }

    /** The model's JSON → one entry per line sent (null where the answer has nothing usable). */
    private fun parse(text: String, count: Int): List<Named?> {
        val result = MutableList<Named?>(count) { null }
        val array = try {
            JSONArray(AiClient.jsonPart(text, '[', ']') ?: return result)
        } catch (e: JSONException) {
            return result
        }
        for (i in 0 until array.length()) {
            val entry = array.optJSONObject(i) ?: continue
            val accepted = accept(entry.optInt("nr", -1), entry.optString("nazwa"), entry.optString("kategoria"), count)
                ?: continue
            result[accepted.first] = accepted.second
        }
        return result
    }

    companion object {
        const val PURPOSE = "polish"

        /** Store or line as a dictionary key: upper case, single spaces. */
        fun key(text: String): String = text.uppercase().replace(Regex("\\s+"), " ").trim()

        /**
         * One line of the model's answer, checked: [nr] counts from 1 and must be one of the [count] lines sent;
         * the name must look like a name. Returns (index, name) or null to keep the name read for that line.
         */
        fun accept(nr: Int, name: String, category: String, count: Int): Pair<Int, Named>? {
            if (nr !in 1..count) return null
            val clean = name.trim().replace(Regex("\\s+"), " ")
            if (clean.isEmpty() || clean.length > 60 || clean.none { it.isLetter() }) return null
            val named = Named(
                clean.replaceFirstChar { it.uppercaseChar() },
                ItemCategory.fromKey(category.trim().uppercase())?.name,
            )
            return nr - 1 to named
        }

        private val SYSTEM = """
            Porządkujesz nazwy pozycji z polskich paragonów sklepowych, żeby znajomi dzielący zakupy wiedzieli, co kupiono.
            Dla każdej linii podaj:
            - "nazwa": pełna, czytelna polska nazwa produktu, bez kasowych skrótów, zaczęta wielką literą; zostaw markę
              i wagę lub pojemność, jeśli są (np. "Mleko Łaciate 3,2% 1 l"). Gdy skrótu nie da się rozszyfrować,
              tylko popraw zapis (spacje, wielkość liter), niczego nie zgaduj. Najwyżej 50 znaków.
            - "kategoria": dokładnie jeden klucz z listy: ${ItemCategory.entries.joinToString(", ") { "${it.name} (${it.label})" }}.
              Linia z ujemną kwotą to zwykle RABAT, opakowanie zwrotne to KAUCJA.
            Odpowiedz wyłącznie listą JSON, po jednym obiekcie na każdą linię, w tej samej kolejności:
            [{"nr": 1, "nazwa": "...", "kategoria": "..."}]
        """.trimIndent()

        private fun prompt(store: String?, lines: List<Pair<String, Long>>): String = buildString {
            append("Sklep: ").append(store?.takeIf { it.isNotBlank() } ?: "nieznany").append('\n')
            append("Linie z paragonu:\n")
            lines.forEachIndexed { i, (name, price) ->
                val sign = if (price < 0) "-" else ""
                append(i + 1).append(". ").append(name).append(" (").append(sign).append(Money.formatInput(price)).append(")\n")
            }
        }
    }
}
