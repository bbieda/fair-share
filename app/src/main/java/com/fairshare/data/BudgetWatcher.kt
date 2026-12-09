package com.fairshare.data

import android.content.Context
import com.fairshare.data.db.FairShareDatabase
import com.fairshare.data.model.Money
import com.fairshare.ui.components.monthTitle
import com.fairshare.ui.notifyIfEnabled
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.YearMonth

/**
 * A notification when my part of this month's spending goes over the monthly budget set in Statystyki (the same
 * sum as the budget card there: my shares, repayments left out). Once per month and budget amount, so a raised
 * budget can be crossed again. Checked after every sync, which follows each change on this phone too, and by the
 * background job (others' expenses with my share).
 */
class BudgetWatcher(
    private val context: Context,
    private val db: FairShareDatabase,
    private val settings: AppSettings,
) {
    private val prefs = context.getSharedPreferences("fairshare_budget", Context.MODE_PRIVATE)
    private val mutex = Mutex()

    suspend fun check(today: LocalDate = LocalDate.now()) = mutex.withLock {
        val budget = settings.monthlyBudgetGrosze.value
        if (budget <= 0) return@withLock
        val me = db.userDao().getMe() ?: return@withLock
        val month = YearMonth.from(today)
        val spent = db.expenseDao()
            .getMyCategoryTotals(me.id, month.atDay(1).toEpochDay(), month.atEndOfMonth().toEpochDay())
            .sumOf { it.total }
        if (spent <= budget) return@withLock
        val key = "$month:$budget"
        if (prefs.getString(KEY_NOTIFIED, null) == key) return@withLock
        prefs.edit().putString(KEY_NOTIFIED, key).apply()
        context.notifyIfEnabled(
            settings,
            "Przekroczony budżet",
            "${monthTitle(month, today)}: Twój udział w wydatkach to ${Money.format(spent)}, " +
                "budżet ${Money.format(budget)} (o ${Money.format(spent - budget)} więcej).",
        )
    }

    private companion object {
        const val KEY_NOTIFIED = "notified"
    }
}
