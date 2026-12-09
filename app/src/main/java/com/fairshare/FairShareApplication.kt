package com.fairshare

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import com.fairshare.data.AppSettings
import com.fairshare.data.ExchangeRates
import com.fairshare.data.ai.AiClient
import com.fairshare.data.ai.InsightWriter
import com.fairshare.data.ai.Insights
import com.fairshare.data.ai.ItemPolisher
import com.fairshare.data.ai.SpendingDigestBuilder
import com.fairshare.data.FairShareRepository
import com.fairshare.data.db.FairShareDatabase
import com.fairshare.data.sync.FairShareApi
import com.fairshare.data.sync.Session
import com.fairshare.data.sync.SyncJobService
import com.fairshare.data.sync.SyncManager
import com.fairshare.ui.ensureNotificationChannel

/** Holds the single database, repository and sync instances for the whole app. */
class FairShareApplication : Application() {
    // a dropped local copy (older app installed over a newer one) is downloaded again from scratch, quietly
    val database: FairShareDatabase by lazy { FairShareDatabase.build(this) { session.cursor = 0L } }
    val settings: AppSettings by lazy { AppSettings(this) }
    /** NBP exchange rates for showing amounts in the currency chosen in Profil. */
    val rates: ExchangeRates by lazy { ExchangeRates(this) }
    val session: Session by lazy { Session(this) }
    /** The FairShare server: sync, and the receipt scanner's AI step (the Gemini key lives on the server). */
    val api: FairShareApi by lazy { FairShareApi(BuildConfig.API_BASE_URL) { session.token } }
    val sync: SyncManager by lazy { SyncManager(this, database, session, api, settings) }
    val repository: FairShareRepository by lazy { FairShareRepository(database, onLocalChange = sync::requestSync) }

    /** Text models through the server (docs/ai.md): item names after a scan, and the weekly spending summary. */
    private val ai: AiClient by lazy { AiClient(api) }
    val itemPolisher: ItemPolisher by lazy { ItemPolisher(ai, database.itemNameDao(), BuildConfig.POLISH_MODELS.modelList()) }
    val insights: Insights by lazy {
        Insights(this, database, settings, SpendingDigestBuilder(database, settings), InsightWriter(ai, BuildConfig.INSIGHTS_MODELS.modelList()))
    }

    private fun String.modelList(): List<String> = split(',').map { it.trim() }.filter { it.isNotEmpty() }

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel(this)
        // Others' changes arrive while the app is closed too (about every 15 minutes)
        SyncJobService.schedule(this)
        // Changes saved offline go out as soon as the phone is online again
        getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = sync.requestSync()
            }
        )
    }
}
