package com.watchbridge.ui.screens

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.watchbridge.filter.NotificationFilter
import com.watchbridge.filter.NotificationFilter.FilterMode
import com.watchbridge.settings.SettingsManager
import com.watchbridge.ui.components.CapsuleButton
import com.watchbridge.ui.components.Footnote
import com.watchbridge.ui.components.Platter
import com.watchbridge.ui.components.SwitchRow
import com.watchbridge.ui.components.WatchList
import com.watchbridge.ui.theme.SystemColors

@Composable
fun NotificationFilterScreen(
    settings: SettingsManager,
    filter: NotificationFilter
) {
    val mode by filter.mode.collectAsState()
    val allowlist by filter.allowlist.collectAsState()
    val blocklist by filter.blocklist.collectAsState()
    val regexPatterns by filter.regexPatterns.collectAsState()
    val regexEnabled by filter.regexEnabled.collectAsState()

    WatchList("Notification Filters") {
        item {
            SwitchRow(
                "Only Listed Apps",
                mode == FilterMode.ALLOWLIST,
                "On: allowlist mode. Off: blocklist mode."
            ) { filter.setMode(if (it) FilterMode.ALLOWLIST else FilterMode.BLOCKLIST) }
        }
        item {
            if (mode == FilterMode.ALLOWLIST) {
                EditField("Allowed bundle IDs", allowlist, filter::setAllowlist)
            } else {
                EditField("Blocked bundle IDs", blocklist, filter::setBlocklist)
            }
        }
        item { Footnote("Comma-separated, e.g. com.apple.MobileSMS") }
        item {
            SwitchRow(
                "Hide by Content",
                regexEnabled,
                "Block notifications whose title or body matches a regex"
            ) { filter.setRegexEnabled(it) }
        }
        if (regexEnabled) {
            item { EditField("Regexes, one per line", regexPatterns, filter::setRegexPatterns) }
        }
        item {
            CapsuleButton("Reset Filters", SystemColors.Red) {
                filter.setAllowlist("")
                filter.setBlocklist("")
                filter.setRegexPatterns("")
                filter.setRegexEnabled(false)
                filter.setMode(FilterMode.BLOCKLIST)
            }
        }
    }
}

@Composable
private fun EditField(title: String, value: String, onChange: (String) -> Unit) {
    Platter {
        Text(title, style = MaterialTheme.typography.caption1, color = SystemColors.SecondaryLabel)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            textStyle = TextStyle(color = Color.White, fontSize = MaterialTheme.typography.body2.fontSize),
            cursorBrush = SolidColor(SystemColors.Blue)
        )
    }
}
