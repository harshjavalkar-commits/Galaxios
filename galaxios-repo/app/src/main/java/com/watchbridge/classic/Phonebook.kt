package com.watchbridge.classic

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale

/**
 * The iPhone's contacts and recent calls, copied to the watch over Phonebook Access (PBAP),
 * the way a car shows them. Copied only when asked or when the copy is a day old, so the
 * phonebook costs nothing in the background. The iPhone asks once whether to share contacts
 * ("Sync Contacts" under the watch in Settings > Bluetooth).
 */
class Phonebook private constructor(private val context: Context) {

    data class Contact(val name: String, val phones: List<String>, val emails: List<String>, val photo: String?)

    enum class CallType { MISSED, RECEIVED, DIALED }

    data class Call(val name: String, val number: String, val type: CallType, val at: Long)

    sealed interface SyncState {
        data object Idle : SyncState
        data object Syncing : SyncState
        data class Failed(val reason: String) : SyncState
    }

    private val dir = File(context.filesDir, "phonebook").apply { mkdirs() }
    private val contactsFile = File(dir, "contacts.json")
    private val callsFile = File(dir, "calls.json")
    private val prefs = context.getSharedPreferences("phonebook", Context.MODE_PRIVATE)

    private val _contacts = MutableStateFlow(readContacts())
    val contacts: StateFlow<List<Contact>> = _contacts.asStateFlow()

    private val _calls = MutableStateFlow(readCalls())
    val calls: StateFlow<List<Call>> = _calls.asStateFlow()

    private val _state = MutableStateFlow<SyncState>(SyncState.Idle)
    val state: StateFlow<SyncState> = _state.asStateFlow()

    val lastContactsSync: Long get() = prefs.getLong(KEY_CONTACTS_SYNCED, 0)

    fun photoFile(contact: Contact): File? = contact.photo?.let { File(dir, it) }?.takeIf { it.exists() }

    /** Copies contacts if the copy is older than [maxAge]; returns whether the copy is fresh. */
    suspend fun syncContactsIfStale(maxAge: Long = DAY): Boolean {
        if (System.currentTimeMillis() - lastContactsSync < maxAge) return true
        return syncContacts()
    }

    suspend fun syncContacts(): Boolean = sync {
        val vcf = ClassicLink.session(context, ClassicLink.PHONEBOOK_SERVICE, ClassicLink.PHONEBOOK_TARGET) {
            it.get("telecom/pb.vcf", "x-bt/phonebook", pullParameters(CONTACT_PROPERTIES, 0xFFFF))
        }
        val cards = VCard.parseAll(String(vcf, Charsets.UTF_8))
        Log.i(TAG, "Got ${cards.size} contacts (${vcf.size / 1024} KB)")
        dir.listFiles { f -> f.name.endsWith(".jpg") }?.forEach { it.delete() }
        val contacts = cards
            // The first card is the iPhone owner's own card
            .filter { it.name.isNotBlank() && (it.phones.isNotEmpty() || it.emails.isNotEmpty()) }
            .mapIndexed { index, card ->
                val photo = card.photo?.let { savePhoto(it, "c$index.jpg") }
                Contact(card.name, card.phones.distinct(), card.emails.distinct(), photo)
            }
            .distinctBy { it.name to it.phones }
            .sortedBy { it.name.lowercase() }
        writeContacts(contacts)
        _contacts.value = contacts
        com.watchbridge.phone.WatchContacts.mirror(context, contacts, ::photoFile)
        prefs.edit().putLong(KEY_CONTACTS_SYNCED, System.currentTimeMillis()).apply()
    }

    /** The last calls, newest first. Small: only what the list shows. */
    suspend fun syncCalls(): Boolean = sync {
        val vcf = ClassicLink.session(context, ClassicLink.PHONEBOOK_SERVICE, ClassicLink.PHONEBOOK_TARGET) {
            it.get("telecom/cch.vcf", "x-bt/phonebook", pullParameters(CALL_PROPERTIES, MAX_CALLS))
        }
        val calls = VCard.parseAll(String(vcf, Charsets.UTF_8)).mapNotNull { card ->
            val number = card.phones.firstOrNull() ?: ""
            val type = card.callType?.let { runCatching { CallType.valueOf(it) }.getOrNull() } ?: return@mapNotNull null
            val at = card.callTime?.let(::parseTime) ?: return@mapNotNull null
            Call(card.name.ifBlank { nameFor(number) ?: number }, number, type, at)
        }.sortedByDescending { it.at }
        Log.i(TAG, "Got ${calls.size} recent calls")
        writeCalls(calls)
        _calls.value = calls
        com.watchbridge.tile.FavouritesTileService.requestUpdate(context)
    }

    private suspend fun sync(work: suspend () -> Unit): Boolean {
        _state.value = SyncState.Syncing
        return try {
            work()
            _state.value = SyncState.Idle
            true
        } catch (e: Exception) {
            Log.w(TAG, "Sync failed", e)
            _state.value = SyncState.Failed(
                if (e is ObexSession.ObexException && e.isRefused) "Allow it on the iPhone: Settings > Bluetooth > ⓘ next to the watch > Sync Contacts"
                else "Couldn't reach the iPhone"
            )
            false
        }
    }

    /** The contact whose name iOS shows in a notification. */
    fun byName(name: String): Contact? {
        val wanted = name.trim()
        return _contacts.value.firstOrNull { it.name.equals(wanted, ignoreCase = true) }
    }

    fun nameFor(number: String): String? {
        val key = numberKey(number) ?: return null
        return _contacts.value.firstOrNull { c -> c.phones.any { numberKey(it) == key } }?.name
    }

    private fun savePhoto(jpeg: ByteArray, name: String): String? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= PHOTO_SIZE) sample *= 2
        val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = sample })
            ?: return null
        val side = minOf(bitmap.width, bitmap.height)
        val square = Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
        val scaled = Bitmap.createScaledBitmap(square, PHOTO_SIZE, PHOTO_SIZE, true)
        File(dir, name).outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        name
    }.getOrNull()

    private fun readContacts(): List<Contact> = runCatching {
        val array = JSONArray(contactsFile.readText())
        List(array.length()) { i ->
            val o = array.getJSONObject(i)
            Contact(o.getString("n"), o.getJSONArray("t").strings(), o.getJSONArray("e").strings(), o.optString("p").ifEmpty { null })
        }
    }.getOrDefault(emptyList())

    private fun writeContacts(contacts: List<Contact>) {
        val array = JSONArray()
        contacts.forEach {
            array.put(JSONObject().put("n", it.name).put("t", JSONArray(it.phones)).put("e", JSONArray(it.emails)).put("p", it.photo ?: ""))
        }
        contactsFile.writeText(array.toString())
    }

    private fun readCalls(): List<Call> = runCatching {
        val array = JSONArray(callsFile.readText())
        List(array.length()) { i ->
            val o = array.getJSONObject(i)
            Call(o.getString("n"), o.getString("t"), CallType.valueOf(o.getString("k")), o.getLong("a"))
        }
    }.getOrDefault(emptyList())

    private fun writeCalls(calls: List<Call>) {
        val array = JSONArray()
        calls.forEach { array.put(JSONObject().put("n", it.name).put("t", it.number).put("k", it.type.name).put("a", it.at)) }
        callsFile.writeText(array.toString())
    }

    private fun JSONArray.strings() = List(length()) { getString(it) }

    companion object {
        private const val TAG = "Phonebook"
        private const val KEY_CONTACTS_SYNCED = "contacts_synced"
        const val DAY = 24 * 60 * 60 * 1000L
        private const val PHOTO_SIZE = 96
        private const val MAX_CALLS = 40

        // PBAP property bits: VERSION 0, FN 1, N 2, PHOTO 3, TEL 7, EMAIL 8, X-IRMC-CALL-DATETIME 28
        private const val CONTACT_PROPERTIES = (1L shl 0) or (1L shl 1) or (1L shl 2) or (1L shl 3) or (1L shl 7) or (1L shl 8)
        private const val CALL_PROPERTIES = (1L shl 0) or (1L shl 1) or (1L shl 2) or (1L shl 7) or (1L shl 28)

        // PBAP application parameters: MaxListCount 0x04, PropertySelector 0x06, Format 0x07 (1 = vCard 3.0)
        fun pullParameters(properties: Long, maxCount: Int) = ObexSession.parameters(
            0x07 to ObexSession.u8(1),
            0x06 to ObexSession.u64(properties),
            0x04 to ObexSession.u16(maxCount)
        )

        /** The last 9 digits: enough to match +971 50… with 050…. */
        fun numberKey(number: String): String? =
            number.filter { it.isDigit() }.takeLast(9).takeIf { it.length >= 6 }

        fun parseTime(value: String): Long? {
            val clean = value.trim().removeSuffix("Z")
            return runCatching {
                SimpleDateFormat("yyyyMMdd'T'HHmmss", Locale.US).parse(clean)?.time
            }.getOrNull()
        }

        @Volatile private var instance: Phonebook? = null
        fun get(context: Context): Phonebook =
            instance ?: synchronized(this) { instance ?: Phonebook(context.applicationContext).also { instance = it } }
    }
}
