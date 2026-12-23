package com.watchbridge.classic

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * For checking the phonebook and messages links from a computer. Only the shell (adb) may
 * send to it: the manifest requires the DUMP permission, which apps can't get.
 *
 *   adb shell am broadcast -n com.watchbridge/.classic.ClassicCheckReceiver -a contacts|calls|messages
 */
class ClassicCheckReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val book = Phonebook.get(app)
                when (intent.action) {
                    "contacts" -> {
                        val ok = book.syncContacts()
                        Log.i(TAG, "contacts ok=$ok count=${book.contacts.value.size} photos=${book.contacts.value.count { it.photo != null }} state=${book.state.value}")
                    }
                    "calls" -> {
                        val ok = book.syncCalls()
                        Log.i(TAG, "calls ok=$ok count=${book.calls.value.size} state=${book.state.value}")
                        book.calls.value.take(3).forEach { Log.i(TAG, "  ${it.type} ${it.at}") }
                    }
                    "messages" -> Log.i(TAG, "folders: " + MessageSender.check(app))
                    "records" -> ClassicLink.publishRecords(app)
                }
            } catch (e: Exception) {
                Log.w(TAG, "${intent.action} failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object { const val TAG = "ClassicCheck" }
}
