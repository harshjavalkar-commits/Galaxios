package com.watchbridge.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.watchbridge.R
import com.watchbridge.phone.PhoneLink
import com.watchbridge.ui.components.CapsuleButton
import com.watchbridge.ui.components.Footnote
import com.watchbridge.ui.components.WatchList
import com.watchbridge.ui.theme.SystemColors

/**
 * The iPhone's shortcuts, chosen in its app. iOS lets an app run a shortcut only while it's on
 * the screen, so with the iPhone locked a tap brings a notification there that runs it.
 */
@Composable
fun ShortcutsScreen() {
    val connected by PhoneLink.connected.collectAsState()
    val names by PhoneLink.shortcuts.collectAsState()
    val answer by PhoneLink.shortcutAnswer.collectAsState()
    var status by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { PhoneLink.clearShortcutAnswer() }

    WatchList("Shortcuts", SystemColors.Indigo) {
        if (!connected) item { Footnote("Open Galaxios on the iPhone to reach it.", SystemColors.Orange) }
        (answer ?: status)?.let { item { Footnote(it) } }
        names.forEach { name ->
            item {
                CapsuleButton(name, color = SystemColors.Indigo, icon = R.drawable.ic_shortcuts, enabled = connected) {
                    status = if (PhoneLink.runShortcut(name)) "Asking the iPhone…" else "The iPhone app isn't connected."
                }
            }
        }
        if (names.isEmpty()) {
            item { Footnote("Choose shortcuts in Galaxios on the iPhone, under Watch > Shortcuts on Watch.") }
        } else {
            item {
                Footnote("They run on the iPhone. Unless Galaxios is open there, tap its notification to run it.")
            }
        }
    }
}
