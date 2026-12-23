package com.watchbridge.notification

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import com.watchbridge.R
import com.watchbridge.classic.ClassicLink
import com.watchbridge.classic.MessageSender
import com.watchbridge.classic.Phonebook
import com.watchbridge.settings.SettingsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Reply on a Messages notification: the text goes to the iPhone over Message Access, and the
 * iPhone sends it as an iMessage or SMS. The iPhone only names the sender, so the number
 * comes from the contacts copied to the watch.
 */
class ReplyReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_TEXT)?.toString()?.trim()
        if (text.isNullOrEmpty()) return
        val sender = intent.getStringExtra(EXTRA_SENDER) ?: return
        val key = intent.getStringExtra(EXTRA_CONVERSATION) ?: return
        val app = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val address = addressOf(app, sender)
                if (address == null) {
                    failed(app, sender, "$sender isn't in the contacts on the watch. Open Phone in Galaxios to update them.")
                    return@launch
                }
                MessageSender.send(app, address, sender, text)
                NotificationRenderer.current?.addReply(key, text)
            } catch (e: Exception) {
                Log.w(TAG, "Reply failed", e)
                failed(
                    app, sender,
                    if (e is com.watchbridge.classic.ObexSession.ObexException && e.isRefused) ALLOW_HINT
                    else "The iPhone didn't answer. Try again near it."
                )
            } finally {
                pending.finish()
            }
        }
    }

    /** A number or an email as iOS shows it for unknown senders, else the contact's first one. */
    private suspend fun addressOf(context: Context, sender: String): String? {
        val raw = sender.trim()
        if ('@' in raw && ' ' !in raw) return raw
        if (raw.count { it.isDigit() } >= 6 && raw.all { it.isDigit() || it in "+-() " }) return raw
        val book = Phonebook.get(context)
        book.byName(raw)?.let { return it.phones.firstOrNull() ?: it.emails.firstOrNull() }
        // Maybe a new contact: copy the contacts again, but not more than once an hour
        book.syncContactsIfStale(maxAge = 60 * 60 * 1000L)
        return book.byName(raw)?.let { it.phones.firstOrNull() ?: it.emails.firstOrNull() }
    }

    private fun failed(context: Context, sender: String, reason: String) {
        val channel = NotificationChannels.channelForCategory(
            com.watchbridge.ancs.AncsConstants.CATEGORY_SOCIAL, SettingsManager(context).isVibrationEnabled
        )
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_galaxios)
            .setContentTitle("Not sent to $sender")
            .setContentText(reason)
            .setStyle(NotificationCompat.BigTextStyle().bigText(reason))
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java).notify(FAILED_ID, notification)
    }

    companion object {
        private const val TAG = "ReplyReceiver"
        private const val KEY_TEXT = "reply"
        private const val EXTRA_SENDER = "sender"
        private const val EXTRA_CONVERSATION = "conversation"
        private const val FAILED_ID = 7

        const val ALLOW_HINT =
            "On the iPhone, open Settings > Bluetooth, tap ⓘ next to the watch and turn on Show Notifications."

        private val QUICK_REPLIES = arrayOf("OK", "On my way", "Can't talk now", "Call you later", "Thanks!", "👍")

        fun action(context: Context, notifId: Int, conversationKey: String, sender: String): NotificationCompat.Action {
            val intent = Intent(context, ReplyReceiver::class.java)
                .putExtra(EXTRA_SENDER, sender)
                .putExtra(EXTRA_CONVERSATION, conversationKey)
                .apply { identifier = "$notifId/reply" }
            // Mutable: the system adds the typed or spoken text to it
            val pending = PendingIntent.getBroadcast(
                context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            val input = RemoteInput.Builder(KEY_TEXT).setLabel("Reply").setChoices(QUICK_REPLIES).build()
            return NotificationCompat.Action.Builder(R.drawable.ic_galaxios, "Reply", pending)
                .addRemoteInput(input)
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                .setShowsUserInterface(false)
                .build()
        }
    }
}
