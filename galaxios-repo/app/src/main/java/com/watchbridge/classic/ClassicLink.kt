package com.watchbridge.classic

import android.annotation.SuppressLint
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.util.Log
import com.watchbridge.ble.BondManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

/**
 * Short classic Bluetooth sessions with the iPhone's phonebook and messages services, the way
 * a car kit uses them. Nothing stays open: each session connects, does one job and closes,
 * so these features cost no battery while they're not being used.
 */
object ClassicLink {

    private const val TAG = "ClassicLink"

    /** Phonebook Access, the iPhone's side (PSE). */
    val PHONEBOOK_SERVICE: UUID = UUID.fromString("0000112f-0000-1000-8000-00805f9b34fb")
    val PHONEBOOK_TARGET: UUID = UUID.fromString("796135f0-f0c5-11d8-0966-0800200c9a66")

    /** Message Access, the iPhone's side (MAS). */
    val MESSAGE_SERVICE: UUID = UUID.fromString("00001132-0000-1000-8000-00805f9b34fb")
    val MESSAGE_TARGET: UUID = UUID.fromString("bb582b40-420c-11db-b0de-0800200c9a66")

    class NotAllowed(message: String) : IOException(message)

    /** Phonebook client (PCE) and message notifications (MNS): what a car kit lists. */
    private val PHONEBOOK_CLIENT: UUID = UUID.fromString("0000112e-0000-1000-8000-00805f9b34fb")
    private val MESSAGE_NOTIFICATIONS: UUID = UUID.fromString("00001133-0000-1000-8000-00805f9b34fb")
    private var records: List<android.bluetooth.BluetoothServerSocket> = emptyList()

    /**
     * Lists the watch as a phonebook and messages client in its Bluetooth service records, as
     * a car kit does. iOS only offers "Sync Contacts" and "Show Notifications" for devices that
     * list these. A listening socket that nobody connects to costs no radio time.
     */
    @SuppressLint("MissingPermission")
    @Synchronized
    fun publishRecords(context: Context) {
        if (records.isNotEmpty()) return
        val adapter = context.getSystemService(android.bluetooth.BluetoothManager::class.java)?.adapter ?: return
        records = listOfNotNull(
            runCatching { adapter.listenUsingRfcommWithServiceRecord("Phonebook Access PCE", PHONEBOOK_CLIENT) }
                .onFailure { Log.w(TAG, "No phonebook record", it) }.getOrNull(),
            runCatching { adapter.listenUsingRfcommWithServiceRecord("MAP MNS", MESSAGE_NOTIFICATIONS) }
                .onFailure { Log.w(TAG, "No messages record", it) }.getOrNull()
        )
        Log.i(TAG, "Published ${records.size} service records")
    }

    /** One session at a time: the iPhone serves one client per service anyway. */
    private val mutex = Mutex()

    @SuppressLint("MissingPermission")
    suspend fun <T> session(
        context: Context,
        service: UUID,
        target: UUID,
        timeoutMillis: Long = 60_000,
        block: (ObexSession) -> T
    ): T = mutex.withLock {
        withContext(Dispatchers.IO) {
            val device = BondManager(context).getBondedDevice()
                ?: throw IOException("No iPhone paired")
            val socket: BluetoothSocket = device.createRfcommSocketToServiceRecord(service)
            // Blocking reads can't be cancelled, so a watchdog closes the socket if the iPhone
            // stops answering
            val watchdog = CoroutineScope(Dispatchers.IO).launch {
                delay(timeoutMillis)
                Log.w(TAG, "Session timed out")
                runCatching { socket.close() }
            }
            try {
                try {
                    socket.connect()
                } catch (e: IOException) {
                    throw NotAllowed("The iPhone didn't open the connection: ${e.message}")
                }
                val obex = ObexSession(socket.inputStream, socket.outputStream)
                obex.connect(target)
                try {
                    block(obex)
                } finally {
                    obex.disconnect()
                }
            } finally {
                watchdog.cancel()
                runCatching { socket.close() }
            }
        }
    }
}
