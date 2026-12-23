package com.watchbridge.phone

import android.content.ContentValues
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.BufferedInputStream
import java.net.URI
import kotlin.coroutines.resume

/**
 * Songs from the iPhone, fetched over the Wi-Fi from the address it sends, into Music/Galaxios,
 * where the watch's Music app finds them.
 */
object WatchMusic {
    private const val TAG = "WatchMusic"

    data class File(val url: String, val name: String, val size: Long)

    /** [progress]: index, count, name, fraction. Returns how many arrived, or throws with why not. */
    suspend fun fetch(context: Context, files: List<File>, progress: (Int, Int, String, Double) -> Unit): Int {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        var callback: ConnectivityManager.NetworkCallback? = null
        // Wear OS keeps Wi-Fi off while Bluetooth does; asking for it turns it on
        val network = withTimeoutOrNull(30_000) {
            suspendCancellableCoroutine<Network> { done ->
                callback = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) { if (done.isActive) done.resume(network) }
                }
                connectivity.requestNetwork(
                    NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), callback!!
                )
            }
        }
        try {
            network ?: error("The watch couldn't join Wi-Fi. Check that it knows your Wi-Fi network.")
            var count = 0
            files.forEachIndexed { index, file ->
                progress(index, files.size, file.name, 0.0)
                save(context, network, file) { fraction -> progress(index, files.size, file.name, fraction) }
                count++
            }
            return count
        } finally {
            callback?.let { runCatching { connectivity.unregisterNetworkCallback(it) } }
        }
    }

    /** Plain HTTP over a socket of that network: the iPhone has no certificate for its own address. */
    private fun save(context: Context, network: Network, file: File, progress: (Double) -> Unit) {
        val uri = URI(file.url)
        network.socketFactory.createSocket(uri.host, uri.port).use { socket ->
            socket.soTimeout = 20_000
            socket.getOutputStream().apply {
                write("GET ${uri.rawPath} HTTP/1.0\r\nHost: ${uri.host}\r\n\r\n".toByteArray())
                flush()
            }
            val input = BufferedInputStream(socket.getInputStream(), 64 * 1024)
            // The status line and headers, up to the blank line
            val head = StringBuilder()
            while (!head.endsWith("\r\n\r\n")) {
                val byte = input.read()
                if (byte < 0 || head.length > 8192) error("The iPhone stopped sending.")
                head.append(byte.toChar())
            }
            if (!head.startsWith("HTTP/1.1 200") && !head.startsWith("HTTP/1.0 200")) error("The iPhone didn't send ${file.name}.")
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Audio.Media.RELATIVE_PATH, "Music/Galaxios")
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val item = resolver.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
                ?: error("The watch couldn't save ${file.name}.")
            try {
                resolver.openOutputStream(item)!!.use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    var reported = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        total += read
                        if (file.size > 0 && total - reported > file.size / 20) {
                            reported = total
                            progress(total.toDouble() / file.size)
                        }
                    }
                    if (file.size > 0 && total < file.size) error("${file.name} didn't arrive whole.")
                }
                resolver.update(item, ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }, null, null)
                Log.i(TAG, "Saved ${file.name}")
            } catch (e: Exception) {
                resolver.delete(item, null, null)
                throw e
            }
        }
    }
}
