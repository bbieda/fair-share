package com.fairshare.data.model

/**
 * Product category of one receipt item, given by the item-name model (docs/ai.md). The key (enum name) is what is
 * stored and synced; the label is what the app shows and what the model chooses from.
 */
enum class ItemCategory(val label: String) {
    PIECZYWO("Pieczywo"),
    NABIAL("Nabiał i jajka"),
    MIESO("Mięso, ryby i wędliny"),
    WARZYWA("Warzywa i owoce"),
    SPOZYWCZE("Produkty sypkie, konserwy i przyprawy"),
    SLODYCZE("Słodycze i przekąski"),
    NAPOJE("Napoje"),
    ALKOHOL("Alkohol"),
    MROZONKI("Mrożonki"),
    GOTOWE("Dania gotowe"),
    CHEMIA("Chemia i środki czystości"),
    HIGIENA("Kosmetyki i higiena"),
    DOM("Dom i kuchnia"),
    ZWIERZETA("Dla zwierząt"),
    KAUCJA("Kaucja"),
    RABAT("Rabat"),
    INNE("Inne");

    companion object {
        fun fromKey(key: String?): ItemCategory? = entries.firstOrNull { it.name == key }

        fun labelOf(key: String?): String? = fromKey(key)?.label
    }
}
