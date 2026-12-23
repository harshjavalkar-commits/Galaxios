package com.watchbridge.phone

import android.content.ContentValues
import android.content.Context
import android.media.MediaRecorder
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * A voice memo on the watch's microphone. Kept in Music/Galaxios on the watch, and sent to the
 * iPhone's Files when it's done. The microphone is on only while recording.
 */
class VoiceMemo(private val context: Context) {
    class Recording(val name: String, val bytes: ByteArray)

    private var recorder: MediaRecorder? = null
    private val file = File(context.cacheDir, "memo.m4a")
    private var startedAt = 0L

    val isRecording get() = recorder != null
    val startedAtMillis get() = startedAt

    fun start(): Boolean = runCatching {
        file.delete()
        recorder = MediaRecorder(context).apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            // Speech: small files, about 15 minutes in what Bluetooth can carry
            setAudioChannels(1)
            setAudioSamplingRate(22_050)
            setAudioEncodingBitRate(48_000)
            setMaxFileSize(Sharing.LARGEST_FILE.toLong() - 64 * 1024)
            setOutputFile(file)
            prepare()
            start()
        }
        startedAt = System.currentTimeMillis()
        true
    }.getOrElse {
        Log.w(TAG, "Couldn't record", it)
        release()
        false
    }

    /** Stops, keeps it in Music on the watch, and returns it to send. */
    fun stop(): Recording? {
        val current = recorder ?: return null
        runCatching { current.stop() }.onFailure { Log.w(TAG, "Recording too short", it) }
        release()
        val bytes = runCatching { file.readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() } ?: return null
        file.delete()
        val name = "Voice Memo " + SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.US).format(Date(startedAt)) + ".m4a"
        keep(name, bytes)
        return Recording(name, bytes)
    }

    fun cancel() {
        runCatching { recorder?.stop() }
        release()
        file.delete()
    }

    private fun release() {
        recorder?.release()
        recorder = null
    }

    private fun keep(name: String, bytes: ByteArray) = runCatching {
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, TYPE)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_MUSIC + "/Galaxios")
        }
        resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)?.let { uri ->
            resolver.openOutputStream(uri)?.use { it.write(bytes) }
        }
    }.onFailure { Log.w(TAG, "Couldn't keep $name", it) }

    companion object {
        private const val TAG = "VoiceMemo"
        const val TYPE = "audio/mp4"
    }
}
