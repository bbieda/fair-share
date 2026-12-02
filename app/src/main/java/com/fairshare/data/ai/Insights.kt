package com.fairshare.data.ai

import android.content.Context
import android.util.Log
import com.fairshare.BuildConfig
import com.fairshare.data.AppSettings
import com.fairshare.data.db.FairShareDatabase
import com.fairshare.data.db.InsightEntity
import com.fairshare.ui.notifyIfEnabled
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters

/**
 * The weekly spending summary (docs/ai.md): written after Sunday 18:00 by the background job
 * ([com.fairshare.data.sync.SyncJobService]) and announced with a notification, or right away with "Podsumuj teraz"
 * in Statystyki. Summaries are kept only on this phone.
 */
class Insights(
    private val context: Context,
    private val db: FairShareDatabase,
    private val settings: AppSettings,
    private val digests: SpendingDigestBuilder,
    private val writer: InsightWriter,
) {
    /** A summary as the screen shows it. */
    data class Summary(
        val id: Long,
        val createdAt: Long,
        val from: LocalDate,
        val to: LocalDate,
        val title: String,
        val text: String,
        val tips: List<InsightWriter.Tip>,
        val model: String,
        val manual: Boolean,
    )

    /** Nothing to summarize or the daily limit is used: the message says which. */
    class NotPossible(message: String) : Exception(message)

    private val dao = db.insightDao()
    private val mutex = Mutex()
    private val prefs = context.getSharedPreferences("fairshare_insights", Context.MODE_PRIVATE)

    /** Newest first. */
    val all: Flow<List<Summary>> = dao.observeAll().map { list -> list.map(::toSummary) }

    /** "Podsumuj teraz". Throws [NotPossible] or [AiClient.AiUnavailable]. */
    suspend fun summarizeNow(): Summary = mutex.withLock {
        if (dao.countManualSince(System.currentTimeMillis() - DAY_MS) >= MANUAL_PER_DAY) {
            throw NotPossible("Dziś były już $MANUAL_PER_DAY podsumowania na żądanie. Kolejne jutro, a tygodniowe przyjdzie samo w niedzielę.")
        }
        write(manual = true)
    }

    /**
     * Called by the background job about every 15 minutes: once a week, after Sunday 18:00, writes the summary and
     * sends a notification (when notifications are on). A week with too few expenses gets none.
     */
    suspend fun runWeeklyIfDue(now: ZonedDateTime = ZonedDateTime.now()) {
        if (db.userDao().getMe() == null) return
        val anchorMs = lastSundayEvening(now).toInstant().toEpochMilli()
        val last = dao.lastAutomaticAt()
        if (last != null && last >= anchorMs) return
        // the first one after installing waits for a Sunday evening instead of coming in the middle of the week
        if (last == null && now.toInstant().toEpochMilli() - anchorMs > DAY_MS) return
        // a try that failed (too few expenses, model busy) is repeated after a while, not every 15 minutes
        if (System.currentTimeMillis() - prefs.getLong(KEY_LAST_TRY, 0L) < RETRY_MS) return
        prefs.edit().putLong(KEY_LAST_TRY, System.currentTimeMillis()).apply()
        val summary = mutex.withLock {
            try {
                write(manual = false)
            } catch (e: NotPossible) {
                Log.i(AiClient.TAG, "podsumowanie tygodnia: ${e.message}")
                null
            } catch (e: AiClient.AiUnavailable) {
                Log.w(AiClient.TAG, "podsumowanie tygodnia: ${e.message}")
                null
            }
        } ?: return
        context.notifyIfEnabled(settings, "Podsumowanie tygodnia", summary.title)
    }

    private suspend fun write(manual: Boolean): Summary {
        val digest = digests.build() ?: throw NotPossible("Zaloguj się, żeby zrobić podsumowanie.")
        if (digest.expenseCount < MIN_EXPENSES) {
            throw NotPossible("W ostatnich 7 dniach masz za mało wydatków na podsumowanie (najmniej $MIN_EXPENSES).")
        }
        if (BuildConfig.DEBUG) Log.d(AiClient.TAG, "podsumowanie, zestawienie dla modelu:\n${digest.toPrompt()}")
        val written = writer.write(digest)
        Log.i(AiClient.TAG, "podsumowanie: ${written.model}, porad: ${written.tips.size}")
        val tips = JSONArray()
        written.tips.forEach { tip -> tips.put(JSONObject().put("text", tip.text).put("saving", tip.saving ?: JSONObject.NULL)) }
        val entity = InsightEntity(
            periodStart = digest.from.toEpochDay(),
            periodEnd = digest.to.toEpochDay(),
            title = written.title,
            body = JSONObject().put("summary", written.summary).put("tips", tips).toString(),
            model = written.model,
            manual = manual,
        )
        return toSummary(entity.copy(id = dao.insert(entity)))
    }

    private fun toSummary(entity: InsightEntity): Summary {
        val body = runCatching { JSONObject(entity.body) }.getOrNull()
        val tips = mutableListOf<InsightWriter.Tip>()
        body?.optJSONArray("tips")?.let { array ->
            for (i in 0 until array.length()) {
                val tip = array.optJSONObject(i) ?: continue
                tips += InsightWriter.Tip(tip.optString("text"), if (tip.isNull("saving")) null else tip.optLong("saving"))
            }
        }
        return Summary(
            id = entity.id,
            createdAt = entity.createdAt,
            from = LocalDate.ofEpochDay(entity.periodStart),
            to = LocalDate.ofEpochDay(entity.periodEnd),
            title = entity.title,
            text = body?.optString("summary").orEmpty(),
            tips = tips,
            model = entity.model,
            manual = entity.manual,
        )
    }

    companion object {
        private const val DAY_MS = 86_400_000L
        private const val RETRY_MS = 2 * 3_600_000L
        private const val MANUAL_PER_DAY = 3
        private const val MIN_EXPENSES = 2
        private const val KEY_LAST_TRY = "weekly_last_try"

        /** The latest Sunday 18:00 (local time) that is not after [now]. */
        fun lastSundayEvening(now: ZonedDateTime): ZonedDateTime {
            val sunday = now.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))
                .withHour(18).withMinute(0).withSecond(0).withNano(0)
            return if (sunday.isAfter(now)) sunday.minusWeeks(1) else sunday
        }
    }
}
