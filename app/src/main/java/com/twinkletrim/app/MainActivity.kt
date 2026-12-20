package com.twinkletrim.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import com.google.android.play.core.review.ReviewManagerFactory
import com.twinkletrim.app.data.Metrics
import com.twinkletrim.app.data.Settings
import com.twinkletrim.app.ui.Gold
import java.time.LocalDate
import com.twinkletrim.app.ui.MainViewModel
import com.twinkletrim.app.ui.TwinkleTrimApp

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Metrics.init(this, Settings(this).usageStats)
        com.twinkletrim.app.data.Variant.installAppCheck(this) // before the first backend call
        enableEdgeToEdge(SystemBarStyle.dark(android.graphics.Color.TRANSPARENT), SystemBarStyle.dark(android.graphics.Color.TRANSPARENT))
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = com.twinkletrim.app.ui.TrimGreen, secondary = Gold, background = com.twinkletrim.app.ui.Brand.Night, surface = com.twinkletrim.app.ui.Brand.Sheet)) {
                TwinkleTrimApp(vm)
            }
        }
        if (savedInstanceState == null) handle(intent)
        com.twinkletrim.app.data.SeasonReminder.schedule(this, vm.holidays)
    }

    /**
     * Play In-App Review: offered once the person comes back from a store tap (they got real value), only from
     * their 2nd engaged day on, at most once per 30 days. Play applies its own quota and may show nothing.
     */
    override fun onResume() {
        super.onResume()
        if (!Metrics.consumeReturnFromStore() || Metrics.engagedDays < 2) return
        val today = LocalDate.now()
        val last = runCatching { LocalDate.parse(Metrics.lastReviewAskDay) }.getOrNull()
        if (last != null && last.plusDays(30).isAfter(today)) return
        val rm = ReviewManagerFactory.create(this)
        rm.requestReviewFlow().addOnCompleteListener { t ->
            if (!t.isSuccessful || isFinishing) return@addOnCompleteListener
            Metrics.lastReviewAskDay = today.toString(); Metrics.reviewAsked()
            rm.launchReviewFlow(this, t.result)
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent); setIntent(intent); handle(intent)
    }

    /** Shared text/links (Google Maps "Share") and geo: URIs open straight into a decorated house. */
    private fun handle(i: android.content.Intent?) {
        // A season reminder: the house reopens on launch as always; switch it to the season that just opened.
        if (i?.action == com.twinkletrim.app.data.SeasonReminder.ACTION) {
            i.getStringExtra(com.twinkletrim.app.data.SeasonReminder.EXTRA_HOLIDAY)?.let { vm.selectHoliday(it); Metrics.reminderOpened(it) }
            return
        }
        val raw = when (i?.action) {
            android.content.Intent.ACTION_SEND -> i.getStringExtra(android.content.Intent.EXTRA_TEXT)
                ?: i.getStringExtra(android.content.Intent.EXTRA_SUBJECT)
            android.content.Intent.ACTION_VIEW -> i.dataString
            else -> null
        } ?: return
        vm.openShared(raw)
    }
}
