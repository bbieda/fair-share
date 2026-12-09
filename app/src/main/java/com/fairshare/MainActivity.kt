package com.fairshare

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.fairshare.data.AppSettings
import com.fairshare.data.model.Money
import com.fairshare.ui.navigation.FairShareApp
import com.fairshare.ui.screens.LogowanieScreen
import com.fairshare.ui.theme.FairShareTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        val app = application as FairShareApplication
        // While the app is on screen: sync now and then every 15 s, so the others' changes show up by themselves
        // (pull down on Grupy or in a group to sync at once; SyncJobService syncs while the app is closed)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    app.sync.syncNow()
                    delay(SYNC_INTERVAL_MS)
                }
            }
        }
        setContent {
            val account by app.session.account.collectAsStateWithLifecycle()
            val themeMode by app.settings.themeMode.collectAsStateWithLifecycle()
            val me by app.repository.me.collectAsStateWithLifecycle(initialValue = null)
            val systemDark = isSystemInDarkTheme()
            val dark = when (themeMode) {
                AppSettings.THEME_LIGHT -> false
                AppSettings.THEME_SYSTEM -> systemDark
                else -> true
            }
            // Amounts are shown in the currency chosen in Profil, converted at the NBP rate (Money is Compose state,
            // so every screen redraws): the stored rate at once, then a fresh one when it is old
            val currency = me?.defaultCurrency ?: "PLN"
            LaunchedEffect(currency) {
                if (currency == "PLN") {
                    Money.showIn("PLN", null, null)
                } else {
                    app.rates.cached(currency).let { Money.showIn(currency, it?.mid, it?.date) }
                    app.rates.get(currency)?.let { Money.showIn(currency, it.mid, it.date) }
                }
            }
            FairShareTheme(darkTheme = dark) {
                if (account == null) LogowanieScreen() else FairShareApp()
            }
        }
    }

    private companion object {
        const val SYNC_INTERVAL_MS = 15_000L
    }
}
