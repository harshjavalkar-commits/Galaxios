package com.watchbridge.phone

import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.core.app.NotificationCompat
import com.watchbridge.R
import com.watchbridge.ancs.AncsConstants
import com.watchbridge.notification.NotificationChannels
import com.watchbridge.update.PhoneInstall
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

/**
 * Text and files between the watch and the iPhone, over the iPhone app's link. Only what
 * someone sends: nothing is watched or copied in the background.
 *
 * A file travels as "F", the length of a JSON header (2 bytes, little-endian), the header
 * ({"name", "type"}) and the bytes. Must match Messages.swift.
 */
object Sharing {
    private const val TAG = "Sharing"
    private const val NOTIFICATION_ID = 8

    /** Enough for photos, apps and watch faces. Larger ones would take many minutes over Bluetooth. */
    const val LARGEST_FILE = 16 * 1024 * 1024

    fun fileMessage(name: String, type: String, bytes: ByteArray): ByteArray {
        val header = JSONObject().put("name", name).put("type", type).toString().toByteArray()
        return ByteBuffer.allocate(3 + header.size + bytes.size).order(ByteOrder.LITTLE_ENDIAN)
            .put('F'.code.toByte()).putShort(header.size.toShort()).put(header).put(bytes).array()
    }

    /** Text from the iPhone: on the watch's clipboard, ready to paste. */
    fun receiveText(context: Context, text: String) {
        context.getSystemService(ClipboardManager::class.java)
            .setPrimaryClip(ClipData.newPlainText("From iPhone", text))
        notify(context, "Copied from iPhone", text, null)
    }

    /** A file from the iPhone: in the watch's Gallery, Music or Downloads, by its kind. */
    fun receiveFile(context: Context, message: ByteArray) {
        val buffer = ByteBuffer.wrap(message).order(ByteOrder.LITTLE_ENDIAN)
        buffer.get()
        val headerSize = buffer.short.toInt() and 0xFFFF
        val header = JSONObject(String(message, 3, headerSize))
        val name = header.optString("name").ifBlank { "File" }.replace('/', '_')
        val type = header.optString("type").ifBlank { "application/octet-stream" }
        val start = 3 + headerSize
        if (PhoneInstall.isApp(name, type)) {
            // Off the Bluetooth thread: the installer copies the whole file
            thread(name = "PhoneInstall") { PhoneInstall.install(context, name, message, start, message.size - start) }
            return
        }
        val uri = save(context, name, type, message, start, message.size - start)
        Log.i(TAG, "Saved a $type of ${message.size - start} bytes")
        val picture = if (type.startsWith("image/")) {
            BitmapFactory.decodeByteArray(message, start, message.size - start, BitmapFactory.Options().apply { inSampleSize = 2 })
        } else null
        val kind = when {
            type.startsWith("image/") -> "Photo"
            type.startsWith("video/") -> "Video"
            type.startsWith("audio/") -> "Recording"
            else -> "File"
        }
        notify(context, "$kind from iPhone", if (uri == null) "Couldn't save $name" else name, picture)
    }

    private fun save(context: Context, name: String, type: String, bytes: ByteArray, offset: Int, length: Int): Uri? {
        val (collection, folder) = when {
            type.startsWith("image/") -> MediaStore.Images.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_PICTURES
            type.startsWith("video/") -> MediaStore.Video.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MOVIES
            type.startsWith("audio/") -> MediaStore.Audio.Media.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_MUSIC
            else -> MediaStore.Downloads.EXTERNAL_CONTENT_URI to Environment.DIRECTORY_DOWNLOADS
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, type)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/Galaxios")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        return runCatching {
            val uri = resolver.insert(collection, values) ?: return null
            resolver.openOutputStream(uri)?.use { it.write(bytes, offset, length) }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            uri
        }.onFailure { Log.w(TAG, "Couldn't save $name", it) }.getOrNull()
    }

    /** After a reset: the settings came back from the iPhone. */
    fun notifyRestored(context: Context) =
        notify(context, "Settings Restored", "Your watch's Galaxios settings came back from the iPhone.", null)

    private fun notify(context: Context, title: String, text: String, picture: android.graphics.Bitmap?) {
        val channel = NotificationChannels.channelForCategory(AncsConstants.CATEGORY_OTHER, vibrate = true)
        val builder = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_galaxios)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setStyle(
                if (picture != null) NotificationCompat.BigPictureStyle().bigPicture(picture)
                else NotificationCompat.BigTextStyle().bigText(text)
            )
        context.getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, builder.build())
    }
}
