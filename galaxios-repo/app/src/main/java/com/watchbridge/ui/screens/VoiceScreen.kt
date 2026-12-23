package com.watchbridge.ui.screens

import android.Manifest
import android.app.Activity
import android.app.RemoteInput
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.watchbridge.R
import com.watchbridge.phone.PhoneLink
import com.watchbridge.phone.VoiceMemo
import com.watchbridge.ui.components.CapsuleButton
import com.watchbridge.ui.components.Footnote
import com.watchbridge.ui.components.SectionHeader
import com.watchbridge.ui.components.WatchList
import com.watchbridge.ui.theme.SystemColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val WEAR_REMOTE_INPUT = "android.support.wearable.input.action.REMOTE_INPUT"
private const val WEAR_REMOTE_INPUTS = "android.support.wearable.input.extra.REMOTE_INPUTS"
private const val KEY_TEXT = "text"

/**
 * Speak to the iPhone: "Remind me to call Omar tomorrow at 5" lands in its Reminders, and
 * voice memos go to its Files. The microphone is on only while someone is talking to it.
 */
@Composable
fun VoiceScreen() {
    val context = LocalContext.current
    val connected by PhoneLink.connected.collectAsState()
    val answer by PhoneLink.reminderAnswer.collectAsState()
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    val memo = remember { VoiceMemo(context) }
    var recording by remember { mutableStateOf(false) }
    var seconds by remember { mutableLongStateOf(0L) }

    DisposableEffect(Unit) { onDispose { memo.cancel() } }
    LaunchedEffect(Unit) { PhoneLink.clearReminderAnswer() }
    LaunchedEffect(recording) {
        while (recording) {
            seconds = (System.currentTimeMillis() - memo.startedAtMillis) / 1000
            delay(500)
        }
    }

    fun remind(text: String?) {
        val words = text?.trim().orEmpty()
        status = when {
            words.isEmpty() -> null
            PhoneLink.addReminder(words) -> "Adding “$words”…"
            else -> "The iPhone app isn't connected."
        }
    }

    val keyboard = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            remind(result.data?.let { RemoteInput.getResultsFromIntent(it)?.getCharSequence(KEY_TEXT)?.toString() })
        }
    }
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            remind(result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull())
        }
    }
    fun listen() {
        PhoneLink.clearReminderAnswer()
        // The watch's own input, with voice and keyboard, as for replies; plain dictation if it has none
        try {
            val input = RemoteInput.Builder(KEY_TEXT).setLabel("Remind me to…").build()
            keyboard.launch(Intent(WEAR_REMOTE_INPUT).putExtra(WEAR_REMOTE_INPUTS, arrayOf(input)))
        } catch (_: ActivityNotFoundException) {
            speech.launch(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PROMPT, "Remind me to…")
            )
        }
    }

    fun record() {
        if (recording) {
            recording = false
            val done = memo.stop() ?: run {
                status = "Nothing was recorded."
                return
            }
            if (!connected) {
                status = "Kept on the watch, in Music. Send it from Share when the iPhone is near."
                return
            }
            status = "Sending to the iPhone…"
            scope.launch {
                status = if (PhoneLink.sendFile(done.name, VoiceMemo.TYPE, done.bytes)) {
                    "Sent. It's in Files on the iPhone, and in Music here."
                } else {
                    "Kept on the watch, in Music. Send it from Share when the iPhone is near."
                }
            }
        } else {
            recording = memo.start()
            seconds = 0
            status = if (recording) null else "The microphone isn't available."
        }
    }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) record() else status = "Galaxios may not use the microphone."
    }

    WatchList("Voice", SystemColors.Orange) {
        if (!connected) item { Footnote("Open Galaxios on the iPhone to reach it.", SystemColors.Orange) }
        item { SectionHeader("Reminders") }
        item { CapsuleButton("Remind Me", icon = R.drawable.ic_mic, enabled = connected) { listen() } }
        val shown = answer ?: status?.takeUnless { recording }
        shown?.let { item { Footnote(it) } }
        item { Footnote("Say what and when, like “call Omar tomorrow at 5”. It goes to Reminders on the iPhone.") }

        item { SectionHeader("Voice Memo") }
        item {
            CapsuleButton(
                if (recording) "Stop  %d:%02d".format(seconds / 60, seconds % 60) else "Record",
                color = SystemColors.Red, icon = if (recording) R.drawable.ic_pause else R.drawable.ic_mic
            ) {
                if (recording || ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                ) record() else microphone.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        item { Footnote("Memos go to Files on the iPhone, in Galaxios, and stay in Music on the watch.") }
    }
}
