package com.watchbridge.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.telecom.TelecomManager
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.wear.compose.material.Icon
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.Text
import com.watchbridge.R
import com.watchbridge.call.CallLink
import com.watchbridge.classic.Phonebook
import com.watchbridge.ui.components.CapsuleButton
import com.watchbridge.ui.components.Footnote
import com.watchbridge.ui.components.PlatterShape
import com.watchbridge.ui.components.SectionHeader
import com.watchbridge.ui.components.Spinner
import com.watchbridge.ui.components.WatchList
import com.watchbridge.ui.components.pressable
import com.watchbridge.ui.theme.SystemColors
import kotlinx.coroutines.launch
import java.io.File

/**
 * Recent calls and contacts from the iPhone, like its Phone app. Tapping one calls through
 * the iPhone with the audio on the watch. The copy is refreshed when this opens: recent calls
 * every time (a few kilobytes), contacts once a day.
 */
@Composable
fun PhoneScreen() {
    val context = LocalContext.current
    val book = remember { Phonebook.get(context) }
    val contacts by book.contacts.collectAsState()
    val calls by book.calls.collectAsState()
    val state by book.state.collectAsState()
    val scope = rememberCoroutineScope()
    var pendingNumber by remember { mutableStateOf<String?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val number = pendingNumber
        pendingNumber = null
        if (granted && number != null) dial(context, number)
    }
    fun call(number: String) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED) {
            dial(context, number)
        } else {
            pendingNumber = number
            permission.launch(Manifest.permission.CALL_PHONE)
        }
    }

    LaunchedEffect(Unit) {
        if (book.syncCalls()) book.syncContactsIfStale()
    }

    WatchList("Phone", SystemColors.Green) {
        when (val s = state) {
            is Phonebook.SyncState.Syncing -> item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Spinner(size = 16.dp)
                    Footnote("  Updating from iPhone")
                }
            }
            is Phonebook.SyncState.Failed -> item { Footnote(s.reason, SystemColors.Orange) }
            else -> Unit
        }

        if (calls.isNotEmpty()) {
            item { SectionHeader("Recents") }
            calls.take(MAX_RECENTS).forEach { recent ->
                item {
                    PersonRow(
                        name = recent.name.ifBlank { recent.number },
                        detail = "${recent.type.label} · ${DateUtils.getRelativeTimeSpanString(recent.at)}",
                        nameColor = if (recent.type == Phonebook.CallType.MISSED) SystemColors.Red else Color.White,
                        photo = null
                    ) { if (recent.number.isNotBlank()) call(recent.number) }
                }
            }
        }

        if (contacts.isNotEmpty()) {
            item { SectionHeader("Contacts") }
            contacts.forEach { contact ->
                val number = contact.phones.firstOrNull() ?: return@forEach
                item {
                    PersonRow(contact.name, number, Color.White, book.photoFile(contact)) { call(number) }
                }
            }
        } else if (state !is Phonebook.SyncState.Syncing) {
            item { Footnote("Contacts appear here once the iPhone shares them.") }
        }

        item {
            CapsuleButton("Update from iPhone", color = null, enabled = state !is Phonebook.SyncState.Syncing) {
                scope.launch { if (book.syncContacts()) book.syncCalls() }
            }
        }
    }
}

private const val MAX_RECENTS = 12

private val Phonebook.CallType.label
    get() = when (this) {
        Phonebook.CallType.MISSED -> "Missed"
        Phonebook.CallType.RECEIVED -> "Incoming"
        Phonebook.CallType.DIALED -> "Outgoing"
    }

@Composable
private fun PersonRow(name: String, detail: String, nameColor: Color, photo: File?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().pressable(onClick = onClick).background(SystemColors.Platter, PlatterShape)
            .defaultMinSize(minHeight = 48.dp).padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Avatar(name, photo)
        Column(Modifier.padding(start = 9.dp).weight(1f)) {
            Text(name, color = nameColor, style = MaterialTheme.typography.body1, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                detail, style = MaterialTheme.typography.caption3, color = MaterialTheme.colors.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Icon(painterResource(R.drawable.ic_phone), "Call", Modifier.size(16.dp), tint = SystemColors.Green)
    }
}

@Composable
private fun Avatar(name: String, photo: File?) {
    val bitmap = remember(photo) { photo?.let { BitmapFactory.decodeFile(it.path) }?.asImageBitmap() }
    if (bitmap != null) {
        Image(bitmap, null, Modifier.size(32.dp).clip(CircleShape), contentScale = ContentScale.Crop)
    } else {
        Box(
            Modifier.size(32.dp).background(SystemColors.Gray, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            val initials = name.split(' ').filter { it.isNotBlank() }.take(2)
                .joinToString("") { it.first().uppercase() }
            Text(initials.ifEmpty { "#" }, style = MaterialTheme.typography.caption2)
        }
    }
}

/** Through the hands-free link: the iPhone places the call, the watch carries the audio. */
internal fun dial(context: Context, number: String) {
    if (!CallLink.isUp(context)) {
        Toast.makeText(
            context, "Connect calls first: on the iPhone, open Settings > Bluetooth and tap the watch.",
            Toast.LENGTH_LONG
        ).show()
        return
    }
    runCatching {
        @Suppress("MissingPermission")
        context.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", number, null), null)
    }.onFailure {
        Toast.makeText(context, "Couldn't call: ${it.message}", Toast.LENGTH_LONG).show()
    }
}
