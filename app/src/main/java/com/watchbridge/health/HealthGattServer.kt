package com.watchbridge.health

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.util.Log
import com.watchbridge.phone.Framing
import com.watchbridge.phone.PhoneLink
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Offers the watch's health data and status to the paired phone, over the Bluetooth link that
 * also carries the notifications:
 *  - the standard Heart Rate service, like a chest strap
 *  - the standard Battery service, like headphones
 *  - Galaxios's own sync service, for the Galaxios app on the iPhone
 *
 * Health data only goes to a bonded phone, over the encrypted link.
 */
@SuppressLint("MissingPermission")
class HealthGattServer(private val context: Context) {

    companion object {
        private const val TAG = "HealthGattServer"
        private const val KEY_SUBSCRIPTIONS = "subscriptions"
        private const val DEFAULT_PAYLOAD = 20
        private const val ATT_NOTIFICATION_HEADER_SIZE = 3
        private const val MAX_ATTRIBUTE_VALUE_SIZE = 512

        // An MTU of 517 leaves 514 bytes after the notification header, but Android
        // still rejects any characteristic value longer than the ATT attribute limit.
        internal fun notificationPayloadSize(mtu: Int): Int =
            (mtu - ATT_NOTIFICATION_HEADER_SIZE).coerceIn(DEFAULT_PAYLOAD, MAX_ATTRIBUTE_VALUE_SIZE)
        private const val SEND_TIMEOUT_MS = 5_000L
        private const val READ_BATCH = 120
        /** Changes arrive in bursts; wake the iPhone once for all of them. */
        private const val ANNOUNCE_DELAY_MS = 3_000L
        /** New health records alone are told this often: each time wakes up the iPhone. */
        private const val RECORDS_SPACING_MS = 2 * 60_000L
        /** The standard message has no time in it, so an old value would be recorded as now. */
        private const val FRESH_HEART_RATE_S = 90L

        private fun standard(short: String) = UUID.fromString("0000$short-0000-1000-8000-00805f9b34fb")
        private val CCCD_UUID = standard("2902")
        private val HEART_RATE_SERVICE = standard("180d")
        private val HEART_RATE_MEASUREMENT = standard("2a37")
        private val BODY_SENSOR_LOCATION = standard("2a38")
        private const val LOCATION_WRIST: Byte = 2
        private val BATTERY_SERVICE = standard("180f")
        private val BATTERY_LEVEL = standard("2a19")

        // Must match SyncProtocol.swift
        private fun sync(part: String) = UUID.fromString("7b1e$part-5c0a-4f6b-9a34-2f6d8c1e57a0")
        private val SYNC_SERVICE = sync("0001")
        private val SYNC_STATUS = sync("0002")
        private val SYNC_DATA = sync("0003")
        private val SYNC_CONTROL = sync("0004")
        private val SYNC_DETAILS = sync("0005")
        /** Messages both ways, see PhoneLink. */
        private val FROM_PHONE = sync("0006")
        private val TO_PHONE = sync("0007")

        /** The running server, if any. */
        @Volatile
        var instance: HealthGattServer? = null
            private set
    }

    private val store = HealthStore.get(context)
    private val prefs = context.getSharedPreferences(HealthStore.PREFS_NAME, Context.MODE_PRIVATE)
    private val manager = context.getSystemService(BluetoothManager::class.java)
    val monitor = WatchMonitor(context)

    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var server: BluetoothGattServer? = null
    private val pendingServices = ArrayDeque<BluetoothGattService>()
    private val devices = mutableSetOf<BluetoothDevice>()
    @Volatile private var payloadSize = DEFAULT_PAYLOAD
    private var transfer: Job? = null

    /** Notified on a binder thread when a bonded iPhone connects to this GATT server. */
    var onPhoneConnected: ((BluetoothDevice) -> Unit)? = null

    /** A long value is read in pieces, which must all come from the same snapshot. */
    @Volatile private var detailsSnapshot = ByteArray(0)

    /** Bluetooth allows one notification at a time; the next waits for this. */
    private val sending = Mutex()
    /** The pieces of one message must arrive one after another. */
    private val messages = Mutex()
    @Volatile private var sent: CompletableDeferred<Boolean>? = null

    @Synchronized
    fun start() {
        if (server != null || manager.adapter?.isEnabled != true) return
        val opened = manager.openGattServer(context, callback)
        if (opened == null) {
            Log.w(TAG, "Couldn't open the GATT server")
            return
        }
        server = opened
        instance = this
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        monitor.start()
        pendingServices.clear()
        pendingServices += listOf(batteryService(), heartRateService(), syncService())
        addNextService()
        scope.launch {
            var announced = monitor.state.value
            var announcedAt = 0L
            var changedAt: Long? = null
            combine(store.revision, monitor.state) { revision, state -> revision to state }
                .distinctUntilChanged().drop(1).collectLatest { (_, state) ->
                    val changed = changedAt ?: SystemClock.elapsedRealtime().also { changedAt = it }
                    var at = changed + ANNOUNCE_DELAY_MS
                    if (state == announced) at = maxOf(at, announcedAt + RECORDS_SPACING_MS)
                    delay(at - SystemClock.elapsedRealtime())
                    changedAt = null
                    announced = state
                    announcedAt = SystemClock.elapsedRealtime()
                    // A newer change mustn't cut this off halfway
                    withContext(NonCancellable) { notifyAll(SYNC_SERVICE, SYNC_STATUS, status()) }
                }
        }
        scope.launch {
            monitor.state.map { it.battery }.distinctUntilChanged().collect { level ->
                if (level != null) notifyAll(BATTERY_SERVICE, BATTERY_LEVEL, byteArrayOf(level.toByte()))
            }
        }
        Log.i(TAG, "Started")
    }

    @Synchronized
    fun stop() {
        val running = server ?: return
        scope.cancel()
        monitor.stop()
        runCatching { running.close() }
        server = null
        if (instance === this) instance = null
        synchronized(devices) { devices.clear() }
        PhoneLink.onConnected(false)
        Log.i(TAG, "Stopped")
    }

    /** Pass on a heart rate right away, as a chest strap would, if it's from just now. */
    fun sendHeartRate(record: HealthRecord) {
        if (System.currentTimeMillis() / 1000 - record.start > FRESH_HEART_RATE_S) return
        scope.launch {
            notifyAll(
                HEART_RATE_SERVICE, HEART_RATE_MEASUREMENT,
                HealthProtocol.heartRateMeasurement(record.value)
            )
        }
    }

    private fun status() =
        HealthProtocol.status(store.storeId, store.newestId(), store.ackedId, monitor.state.value)

    // --- Services ------------------------------------------------------------------------------

    private fun service(uuid: UUID, vararg characteristics: BluetoothGattCharacteristic) =
        BluetoothGattService(uuid, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply {
            characteristics.forEach { addCharacteristic(it) }
        }

    private fun batteryService() = service(
        BATTERY_SERVICE,
        notifying(BATTERY_LEVEL, read = BluetoothGattCharacteristic.PERMISSION_READ)
    )

    private fun heartRateService() = service(
        HEART_RATE_SERVICE,
        notifying(HEART_RATE_MEASUREMENT),
        readable(BODY_SENSOR_LOCATION, BluetoothGattCharacteristic.PERMISSION_READ)
    )

    private fun syncService() = service(
        SYNC_SERVICE,
        notifying(SYNC_STATUS, read = BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED),
        notifying(SYNC_DATA),
        BluetoothGattCharacteristic(
            SYNC_CONTROL,
            BluetoothGattCharacteristic.PROPERTY_WRITE,
            BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED
        ),
        readable(SYNC_DETAILS, BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED),
        BluetoothGattCharacteristic(
            FROM_PHONE,
            BluetoothGattCharacteristic.PROPERTY_WRITE or
                BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED
        ),
        notifying(TO_PHONE)
    )

    private fun readable(uuid: UUID, permission: Int) =
        BluetoothGattCharacteristic(uuid, BluetoothGattCharacteristic.PROPERTY_READ, permission)

    private fun notifying(uuid: UUID, read: Int = 0) = BluetoothGattCharacteristic(
        uuid,
        BluetoothGattCharacteristic.PROPERTY_NOTIFY or
            if (read != 0) BluetoothGattCharacteristic.PROPERTY_READ else 0,
        read
    ).apply {
        addDescriptor(
            BluetoothGattDescriptor(
                CCCD_UUID,
                BluetoothGattDescriptor.PERMISSION_READ or
                    BluetoothGattDescriptor.PERMISSION_WRITE_ENCRYPTED
            )
        )
    }

    /** Android adds one service at a time: the next only after onServiceAdded. */
    private fun addNextService() {
        val next = pendingServices.removeFirstOrNull() ?: return
        if (server?.addService(next) != true) Log.w(TAG, "Couldn't add ${next.uuid}")
    }

    // --- Subscriptions -------------------------------------------------------------------------

    /**
     * A bonded phone's subscriptions outlast the connection: it doesn't have to subscribe again
     * after a reconnect, so they're saved.
     */
    private fun key(device: BluetoothDevice, characteristic: UUID) = "${device.address}/$characteristic"

    private fun isSubscribed(device: BluetoothDevice, characteristic: UUID): Boolean =
        key(device, characteristic) in prefs.getStringSet(KEY_SUBSCRIPTIONS, emptySet()).orEmpty()

    private fun setSubscribed(device: BluetoothDevice, characteristic: UUID, on: Boolean) {
        val current = prefs.getStringSet(KEY_SUBSCRIPTIONS, emptySet()).orEmpty()
        val key = key(device, characteristic)
        prefs.edit().putStringSet(KEY_SUBSCRIPTIONS, if (on) current + key else current - key).apply()
        Log.i(TAG, "Phone ${if (on) "subscribed to" else "unsubscribed from"} $characteristic")
    }

    private fun isTrusted(device: BluetoothDevice) = device.bondState == BluetoothDevice.BOND_BONDED

    // --- Sending -------------------------------------------------------------------------------

    private suspend fun notifyAll(service: UUID, characteristic: UUID, value: ByteArray) {
        val connected = synchronized(devices) { devices.toList() }
        for (device in connected) notify(device, service, characteristic, value)
    }

    @Suppress("DEPRECATION") // The replacement only exists on Android 13+
    private suspend fun notify(
        device: BluetoothDevice, service: UUID, characteristic: UUID, value: ByteArray
    ): Boolean {
        if (value.size > MAX_ATTRIBUTE_VALUE_SIZE) {
            Log.w(TAG, "Skipping oversized GATT notification: ${value.size} bytes for $characteristic")
            return false
        }
        if (!isTrusted(device) || !isSubscribed(device, characteristic)) return false
        return sending.withLock {
            val gatt = server ?: return@withLock false
            val target = gatt.getService(service)?.getCharacteristic(characteristic)
                ?: return@withLock false
            val done = CompletableDeferred<Boolean>()
            sent = done
            val started = if (Build.VERSION.SDK_INT >= 33) {
                gatt.notifyCharacteristicChanged(device, target, false, value) ==
                    BluetoothStatusCodes.SUCCESS
            } else {
                target.value = value
                gatt.notifyCharacteristicChanged(device, target, false)
            }
            started && withTimeoutOrNull(SEND_TIMEOUT_MS) { done.await() } == true
        }
    }

    private fun listener(): BluetoothDevice? = synchronized(devices) { devices.toList() }
        .firstOrNull { isTrusted(it) && isSubscribed(it, TO_PHONE) }

    private fun updateListening() = PhoneLink.onConnected(listener() != null)

    /** Sends a message to the Galaxios app on the iPhone; false if it didn't get there. */
    suspend fun sendMessage(message: ByteArray): Boolean = messages.withLock {
        val device = listener() ?: return@withLock false
        Framing.split(message, payloadSize).all { notify(device, SYNC_SERVICE, TO_PHONE, it) }
    }

    private fun sendRecords(device: BluetoothDevice, afterId: Long) {
        transfer?.cancel()
        transfer = scope.launch {
            var last = afterId
            var count = 0
            while (true) {
                val batch = store.after(last, READ_BATCH)
                if (batch.isEmpty()) break
                for (chunk in batch.chunked(HealthProtocol.recordsPerFrame(payloadSize))) {
                    val frame = HealthProtocol.recordsFrame(chunk)
                    if (!notify(device, SYNC_SERVICE, SYNC_DATA, frame)) {
                        Log.w(TAG, "Sending stopped after $count records; the phone will ask again")
                        return@launch
                    }
                    last = chunk.last().id
                    count += chunk.size
                }
            }
            notify(device, SYNC_SERVICE, SYNC_DATA, HealthProtocol.endFrame(last))
            Log.i(TAG, "Sent $count records")
        }
    }

    // --- Requests from the phone ---------------------------------------------------------------

    private val callback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            val connected = newState == BluetoothProfile.STATE_CONNECTED
            synchronized(devices) { if (connected) devices += device else devices -= device }
            if (!connected) {
                payloadSize = DEFAULT_PAYLOAD
                transfer?.cancel()
                sent?.complete(false)
            }
            updateListening()
            Log.i(TAG, "Phone ${if (connected) "connected" else "disconnected"}")
            if (connected && isTrusted(device)) {
                onPhoneConnected?.invoke(device)
            }
        }

        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            Log.i(TAG, "Service ${service.uuid} added: status=$status")
            addNextService()
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            payloadSize = notificationPayloadSize(mtu)
            Log.i(TAG, "MTU $mtu")
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            sent?.complete(status == BluetoothGatt.GATT_SUCCESS)
        }

        override fun onCharacteristicReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int,
            characteristic: BluetoothGattCharacteristic
        ) {
            val value = when (characteristic.uuid) {
                BODY_SENSOR_LOCATION -> byteArrayOf(LOCATION_WRIST)
                BATTERY_LEVEL -> monitor.state.value.battery?.let { byteArrayOf(it.toByte()) }
                SYNC_STATUS -> if (isTrusted(device)) status() else null
                SYNC_DETAILS -> if (isTrusted(device)) {
                    if (offset == 0) detailsSnapshot = monitor.details(store)
                    detailsSnapshot
                } else null
                else -> null
            }
            respond(device, requestId, offset, value, BluetoothGatt.GATT_READ_NOT_PERMITTED)
        }

        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice, requestId: Int, characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray
        ) {
            if (characteristic.uuid == FROM_PHONE && isTrusted(device) && !preparedWrite) {
                if (responseNeeded) {
                    server?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, null)
                }
                PhoneLink.receive(value)
                return
            }
            val command = HealthProtocol.parseCommand(value)
                .takeIf { characteristic.uuid == SYNC_CONTROL && isTrusted(device) && !preparedWrite }
            if (responseNeeded) {
                server?.sendResponse(
                    device, requestId,
                    if (command != null) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_WRITE_NOT_PERMITTED,
                    offset, null
                )
            }
            synchronized(devices) { devices += device }
            when (command) {
                is HealthProtocol.Command.ReadAfter -> sendRecords(device, command.id)
                is HealthProtocol.Command.Ack -> {
                    store.acknowledge(command.id)
                    Log.i(TAG, "The iPhone has everything up to ${command.id}")
                }
                null -> Log.w(TAG, "Ignored an unexpected write")
            }
        }

        override fun onDescriptorReadRequest(
            device: BluetoothDevice, requestId: Int, offset: Int, descriptor: BluetoothGattDescriptor
        ) {
            respond(
                device, requestId, offset,
                if (isSubscribed(device, descriptor.characteristic.uuid)) {
                    BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                } else {
                    BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
                },
                BluetoothGatt.GATT_FAILURE
            )
        }

        override fun onDescriptorWriteRequest(
            device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray
        ) {
            val accepted = descriptor.uuid == CCCD_UUID && isTrusted(device)
            if (accepted) {
                synchronized(devices) { devices += device }
                setSubscribed(
                    device, descriptor.characteristic.uuid,
                    value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                )
                updateListening()
            }
            if (responseNeeded) {
                server?.sendResponse(
                    device, requestId,
                    if (accepted) BluetoothGatt.GATT_SUCCESS else BluetoothGatt.GATT_WRITE_NOT_PERMITTED,
                    offset, null
                )
            }
        }
    }

    private fun respond(
        device: BluetoothDevice, requestId: Int, offset: Int, value: ByteArray?, failure: Int
    ) {
        if (value == null || offset > value.size) {
            server?.sendResponse(device, requestId, failure, offset, null)
        } else {
            server?.sendResponse(
                device, requestId, BluetoothGatt.GATT_SUCCESS, offset,
                value.copyOfRange(offset, value.size)
            )
        }
    }
}
