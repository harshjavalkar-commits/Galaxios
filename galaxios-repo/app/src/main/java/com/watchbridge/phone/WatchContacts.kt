package com.watchbridge.phone

import android.Manifest
import android.content.ContentProviderOperation
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.Photo
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import android.provider.ContactsContract.Data
import android.provider.ContactsContract.RawContacts
import android.util.Log
import androidx.core.content.ContextCompat
import com.watchbridge.classic.Phonebook
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * The iPhone's contacts in the watch's own Contacts app, so its Phone app, messages and call
 * screens show names. Only the contacts Galaxios put there are ever changed or removed: they're
 * marked with [MARK] and keep a fingerprint, so an unchanged contact isn't written again.
 */
object WatchContacts {
    private const val TAG = "WatchContacts"
    private const val MARK = "galaxios"
    private const val PREFS = "watch_contacts"
    private const val KEY_ON = "on"
    private const val BATCH = 300

    val permissions = arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)

    fun isAllowed(context: Context) = permissions.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    fun isOn(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_ON, true) && isAllowed(context)

    fun setOn(context: Context, on: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_ON, on).apply()
        val book = Phonebook.get(context)
        if (on) mirror(context, book.contacts.value, book::photoFile) else removeAll(context)
    }

    /** Brings the watch's copy in line with [contacts]. Call off the main thread. */
    @Synchronized
    fun mirror(context: Context, contacts: List<Phonebook.Contact>, photo: (Phonebook.Contact) -> File?) {
        if (!isOn(context)) return
        runCatching {
            val resolver = context.contentResolver
            val existing = mutableMapOf<String, Pair<Long, String?>>()   // key → raw id, fingerprint
            resolver.query(
                RawContacts.CONTENT_URI, arrayOf(RawContacts._ID, RawContacts.SOURCE_ID, RawContacts.SYNC2),
                "${RawContacts.SYNC1} = ? AND ${RawContacts.DELETED} = 0", arrayOf(MARK), null
            )?.use { c ->
                while (c.moveToNext()) existing[c.getString(1) ?: continue] = c.getLong(0) to c.getString(2)
            }

            val wanted = contacts.associateBy { "${it.name}|${it.phones.joinToString(",")}" }
            val ops = ArrayList<ContentProviderOperation>()
            var added = 0
            var removed = 0
            fun flush() {
                if (ops.isEmpty()) return
                resolver.applyBatch(ContactsContract.AUTHORITY, ops)
                ops.clear()
            }

            // Gone from the iPhone, or changed (written again below)
            for ((key, row) in existing) {
                val contact = wanted[key]
                if (contact != null && fingerprint(contact, photo) == row.second) continue
                ops += ContentProviderOperation.newDelete(
                    RawContacts.CONTENT_URI.buildUpon()
                        .appendQueryParameter(ContactsContract.CALLER_IS_SYNCADAPTER, "true").build()
                ).withSelection("${RawContacts._ID} = ?", arrayOf(row.first.toString())).build()
                removed++
                if (ops.size >= BATCH) flush()
            }
            flush()

            for ((key, contact) in wanted) {
                val print = fingerprint(contact, photo)
                if (existing[key]?.second == print) continue
                val first = ops.size
                ops += ContentProviderOperation.newInsert(RawContacts.CONTENT_URI)
                    .withValue(RawContacts.ACCOUNT_TYPE, null)
                    .withValue(RawContacts.ACCOUNT_NAME, null)
                    .withValue(RawContacts.SOURCE_ID, key)
                    .withValue(RawContacts.SYNC1, MARK)
                    .withValue(RawContacts.SYNC2, print)
                    .build()
                fun row(mime: String) = ContentProviderOperation.newInsert(Data.CONTENT_URI)
                    .withValueBackReference(Data.RAW_CONTACT_ID, first)
                    .withValue(Data.MIMETYPE, mime)
                ops += row(StructuredName.CONTENT_ITEM_TYPE).withValue(StructuredName.DISPLAY_NAME, contact.name).build()
                contact.phones.distinctBy { Phonebook.numberKey(it) ?: it }.forEach {
                    ops += row(Phone.CONTENT_ITEM_TYPE).withValue(Phone.NUMBER, it)
                        .withValue(Phone.TYPE, Phone.TYPE_MOBILE).build()
                }
                contact.emails.forEach {
                    ops += row(Email.CONTENT_ITEM_TYPE).withValue(Email.ADDRESS, it)
                        .withValue(Email.TYPE, Email.TYPE_OTHER).build()
                }
                thumbnail(photo(contact))?.let {
                    ops += row(Photo.CONTENT_ITEM_TYPE).withValue(Photo.PHOTO, it).build()
                }
                added++
                if (ops.size >= BATCH) flush()
            }
            flush()
            if (added + removed > 0) Log.i(TAG, "Watch contacts: $added written, $removed removed")
        }.onFailure { Log.w(TAG, "Couldn't update the watch's contacts", it) }
    }

    /** Takes back everything Galaxios added, and nothing else. */
    fun removeAll(context: Context) {
        if (!isAllowed(context)) return
        runCatching {
            context.contentResolver.delete(
                RawContacts.CONTENT_URI.buildUpon()
                    .appendQueryParameter(ContactsContract.CALLER_IS_SYNCADAPTER, "true").build(),
                "${RawContacts.SYNC1} = ?", arrayOf(MARK)
            )
        }.onFailure { Log.w(TAG, "Couldn't remove the watch's copies", it) }
    }

    private fun fingerprint(contact: Phonebook.Contact, photo: (Phonebook.Contact) -> File?): String =
        listOf("2", contact.name, contact.phones.joinToString(","), contact.emails.joinToString(","),
            photo(contact)?.length()?.toString().orEmpty()).joinToString("|").hashCode().toString()

    /** A small JPEG: the watch shows contact pictures as small circles. */
    private fun thumbnail(file: File?): ByteArray? {
        if (file == null) return null
        return runCatching {
            val bitmap = BitmapFactory.decodeFile(file.path) ?: return null
            val shorter = minOf(bitmap.width, bitmap.height)
            val scale = minOf(1f, 192f / shorter)
            val scaled = android.graphics.Bitmap.createScaledBitmap(
                bitmap, (bitmap.width * scale).toInt().coerceAtLeast(1), (bitmap.height * scale).toInt().coerceAtLeast(1), true
            )
            ByteArrayOutputStream().also { scaled.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        }.getOrNull()
    }
}
