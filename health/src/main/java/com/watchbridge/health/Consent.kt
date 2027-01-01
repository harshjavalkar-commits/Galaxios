package com.watchbridge.health

import android.content.Context
import android.content.Context.MODE_PRIVATE
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.watchbridge.R
import com.watchbridge.ui.components.CapsuleButton
import com.watchbridge.ui.components.Footnote
import com.watchbridge.ui.components.Platter
import com.watchbridge.ui.components.WatchList
import com.watchbridge.ui.theme.SystemColors
import java.io.File

/**
 * Whether the wearer agreed to what's measured and where it goes. Until then no sensor is read,
 * not even when the iPhone or a run asks, and nothing is sent.
 */
object Consent {
    /** Raised when the text changes in a way people have to agree to again. */
    private const val VERSION = 1
    private const val PREFS = "consent"
    private const val KEY = "version"

    fun given(context: Context): Boolean =
        context.getSharedPreferences(PREFS, MODE_PRIVATE).getInt(KEY, 0) >= VERSION

    fun give(context: Context) {
        context.getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(KEY, VERSION).apply()
        // Overnight tracking may have been waiting for this
        Night.schedule(context)
        Night.announce(context)
        Checks.schedule(context)
    }

    /** Stops everything, and deletes what this app keeps on the watch. */
    fun withdraw(context: Context) {
        // First, so that a night or run that ends now isn't sent
        context.getSharedPreferences(PREFS, MODE_PRIVATE).edit().clear().apply()
        Night.set(context, Night.settings(context).copy(on = false))
        TrackingService.command(context, TrackingService.STOP_RUN)
        Checks.clear(context)
        val language = MeasureActivity.savedLanguage(context)
        context.getSharedPreferences("health", MODE_PRIVATE).edit().clear().apply()
        MeasureActivity.saveLanguage(context, language)
        File(context.filesDir, "night.jsonl").delete()
        BodyCompositionTileService.requestUpdate(context)
        EcgQuickTileService.requestUpdate(context)
    }
}

/** The first thing the app shows. */
@Composable
fun ConsentScreen(onAgree: () -> Unit, onDecline: () -> Unit) {
    WatchList(stringResource(R.string.consent_title), SystemColors.Pink) {
        item { Footnote(stringResource(R.string.consent_intro)) }
        explanation()
        item { CapsuleButton(stringResource(R.string.consent_agree), SystemColors.Blue, onClick = onAgree) }
        item { CapsuleButton(stringResource(R.string.consent_not_now), null, onClick = onDecline) }
    }
}

/** The same again, from the menu, and the way to change one's mind. */
@Composable
fun PrivacyScreen(onWithdraw: () -> Unit, onClose: () -> Unit) {
    var sure by remember { mutableStateOf(false) }
    if (sure) {
        WatchList(stringResource(R.string.consent_withdraw)) {
            item { Footnote(stringResource(R.string.consent_withdraw_sure)) }
            item { CapsuleButton(stringResource(R.string.consent_withdraw), SystemColors.Red, onClick = onWithdraw) }
            item { CapsuleButton(stringResource(R.string.measure_cancel), null) { sure = false } }
        }
    } else {
        WatchList(stringResource(R.string.privacy_title)) {
            explanation()
            item { CapsuleButton(stringResource(R.string.measure_done), SystemColors.Blue, onClick = onClose) }
            item { CapsuleButton(stringResource(R.string.consent_withdraw), null) { sure = true } }
        }
    }
}

private fun ScalingLazyListScope.explanation() {
    listOf(
        R.string.consent_what_title to R.string.consent_what,
        R.string.consent_where_title to R.string.consent_where,
        R.string.consent_choice_title to R.string.consent_choice,
        R.string.consent_medical_title to R.string.consent_medical,
        R.string.consent_provider_title to R.string.consent_provider
    ).forEach { (title, text) ->
        item {
            Platter(padding = PaddingValues(horizontal = 22.dp, vertical = 14.dp)) {
                Text(stringResource(title), style = MaterialTheme.typography.button)
                Text(
                    stringResource(text), style = MaterialTheme.typography.caption2,
                    color = MaterialTheme.colors.onSurfaceVariant, textAlign = TextAlign.Start
                )
            }
        }
    }
    item { Footnote(stringResource(R.string.consent_policy)) }
}
