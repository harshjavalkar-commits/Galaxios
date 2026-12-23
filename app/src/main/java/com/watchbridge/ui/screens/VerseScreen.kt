package com.watchbridge.ui.screens

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.watchbridge.phone.PhoneLink
import com.watchbridge.ui.components.Footnote
import com.watchbridge.ui.components.WatchList
import com.watchbridge.ui.theme.SystemColors

/** Today's verse from the Quran, in Arabic and English. */
@Composable
fun VerseScreen() {
    val verse by PhoneLink.verse.collectAsState()
    WatchList("Today's Verse", SystemColors.Teal) {
        val current = verse
        if (current == null) {
            item { Footnote("Open Galaxios on the iPhone once to get today's verse.") }
            return@WatchList
        }
        item {
            Text(
                current.arabic,
                // The watch's own font has the Arabic letters and marks
                fontFamily = FontFamily.Default, fontSize = 21.sp, lineHeight = 36.sp,
                style = MaterialTheme.typography.body1.copy(textDirection = TextDirection.Rtl),
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp)
            )
        }
        item {
            Text(
                current.english, style = MaterialTheme.typography.body2, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp, start = 4.dp, end = 4.dp)
            )
        }
        item { Footnote(current.reference, SystemColors.Teal) }
    }
}
