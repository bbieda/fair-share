package com.fairshare.data.ai

import com.fairshare.data.AppSettings
import com.fairshare.data.db.FairShareDatabase
import com.fairshare.data.db.GroupTotal
import com.fairshare.data.db.ItemTotal
import com.fairshare.data.model.ExpenseCategory
import com.fairshare.data.model.ItemCategory
import com.fairshare.data.model.Money
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * One week of my spending, counted here from the local database (docs/ai.md). The summary model gets only this
 * text: no friends' names, no e-mails, and nothing it would have to add up itself. Amounts in grosze.
 */
data class Digest(
    val from: LocalDate,
    val to: LocalDate,
    val currency: String,
    /** My part of the spending (repayments left out), this week and the week before. */
    val total: Long,
    val previousTotal: Long,
    val expenseCount: Int,
    /** Expense category label → amount, this week, largest first; and the week before by label. */
    val categories: List<Pair<String, Long>>,
    val previousCategories: Map<String, Long>,
    /** Product category of receipt items (item-name model) → amount. */
    val itemCategories: List<Pair<String, Long>>,
    val topItems: List<ItemTotal>,
    val groups: List<GroupTotal>,
    /** This month so far, and the monthly budget from Statystyki (0 = none). */
    val monthTotal: Long,
    val monthBudget: Long,
) {
    /** The largest amount anywhere in the digest: a tip quoting more than this is made up. */
    val largestAmount: Long
        get() = (listOf(total, previousTotal, monthTotal, monthBudget) + groups.map { it.total }).max()

    fun toPrompt(): String = buildString {
        val day = DateTimeFormatter.ofPattern("d.MM.yyyy")
        fun money(grosze: Long) = Money.format(grosze, currency = currency)
        appendLine("Okres: ${from.format(day)} – ${to.format(day)} (ostatnie 7 dni). Kwoty to mój udział w wydatkach, bez spłat między znajomymi.")
        appendLine("Razem: ${money(total)}; liczba wydatków: $expenseCount; w poprzednich 7 dniach: ${money(previousTotal)}.")
        if (categories.isNotEmpty()) {
            appendLine("Kategorie wydatków:")
            categories.forEach { (label, amount) ->
                appendLine("- $label: ${money(amount)} (poprzednio ${money(previousCategories[label] ?: 0L)})")
            }
        }
        if (itemCategories.isNotEmpty()) {
            appendLine("Produkty z paragonów według rodzaju:")
            itemCategories.forEach { (label, amount) -> appendLine("- $label: ${money(amount)}") }
        }
        if (topItems.isNotEmpty()) {
            appendLine("Pozycje z paragonów, na które poszło najwięcej:")
            topItems.forEach { item ->
                appendLine("- ${item.name}: ${money(item.total)}" + if (item.count > 1) " (${item.count} razy)" else "")
            }
        }
        if (groups.isNotEmpty()) {
            appendLine("Grupy:")
            groups.forEach { group ->
                appendLine("- ${group.groupName}: cała grupa ${money(group.total)}, mój udział ${money(group.mine)}, wydatków: ${group.count}")
            }
        }
        append("Ten miesiąc do dziś: ${money(monthTotal)}")
        if (monthBudget > 0) append(", miesięczny budżet ${money(monthBudget)} (dzień ${to.dayOfMonth} z ${to.lengthOfMonth()})")
        appendLine(".")
    }
}

/** Builds the [Digest] of the 7 days ending today. */
class SpendingDigestBuilder(private val db: FairShareDatabase, private val settings: AppSettings) {

    /** Null when nobody is logged in on this phone. */
    suspend fun build(today: LocalDate = LocalDate.now()): Digest? {
        val me = db.userDao().getMe() ?: return null
        val expenses = db.expenseDao()
        val from = today.minusDays(6).toEpochDay()
        val to = today.toEpochDay()
        val previousFrom = from - 7
        val previousTo = from - 1
        val categories = expenses.getMyCategoryTotals(me.id, from, to)
        val previous = expenses.getMyCategoryTotals(me.id, previousFrom, previousTo)
        return Digest(
            from = LocalDate.ofEpochDay(from),
            to = today,
            currency = me.defaultCurrency,
            total = categories.sumOf { it.total },
            previousTotal = previous.sumOf { it.total },
            expenseCount = expenses.getMyExpenseCount(me.id, from, to),
            categories = categories.map { ExpenseCategory.labelOf(it.category) to it.total },
            previousCategories = previous.associate { ExpenseCategory.labelOf(it.category) to it.total },
            itemCategories = expenses.getMyItemCategoryTotals(me.id, from, to)
                .map { (ItemCategory.labelOf(it.category) ?: "Bez rodzaju") to it.total },
            topItems = expenses.getMyItemTotals(me.id, from, to, limit = 12),
            groups = expenses.getGroupTotals(me.id, from, to),
            monthTotal = expenses.getMyCategoryTotals(me.id, today.withDayOfMonth(1).toEpochDay(), to).sumOf { it.total },
            monthBudget = settings.monthlyBudgetGrosze.value,
        )
    }
}
