package com.watchbridge.ui.screens

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.watchbridge.R
import com.watchbridge.phone.WatchModel
import com.watchbridge.ui.components.CapsuleButton
import com.watchbridge.ui.components.Footnote
import com.watchbridge.ui.components.IconBadge
import com.watchbridge.ui.components.WatchList
import com.watchbridge.ui.theme.SystemColors

@Composable
fun OnboardingScreen(onComplete: () -> Unit) {
    WatchList(null, SystemColors.Blue) {
        item {
            Box(Modifier.padding(top = 4.dp)) { IconBadge(R.drawable.ic_galaxios, SystemColors.Blue, 52.dp) }
        }
        item { Text("Welcome to\nGalaxios", style = MaterialTheme.typography.title2, textAlign = TextAlign.Center) }
        item { Footnote("Your iPhone and your ${WatchModel.family}, together.") }
        item { Feature(R.drawable.ic_notif_social, SystemColors.Green, "Notifications", "And calls, on your wrist") }
        item { Feature(R.drawable.ic_health, SystemColors.Pink, "Health", "Into Apple Health") }
        item { Feature(R.drawable.ic_run, SystemColors.Orange, "Workouts", "With map and splits") }
        item {
            Footnote("Allow Bluetooth when asked, then pair: this watch shows up as Galaxios in your iPhone's Bluetooth settings.")
        }
        item {
            Footnote("No Android phone? After a reset, try this: tap the Wear icon on the welcome screen about 5 times, then hold it for 3 to 4 seconds to skip the phone setup.")
        }
        item { CapsuleButton("Get Started", onClick = onComplete) }
    }
}

@Composable
private fun Feature(@DrawableRes icon: Int, color: Color, title: String, detail: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), null, Modifier.size(26.dp), tint = color)
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, style = MaterialTheme.typography.title3)
            Text(detail, style = MaterialTheme.typography.caption1, color = MaterialTheme.colors.onSurfaceVariant)
        }
    }
}
