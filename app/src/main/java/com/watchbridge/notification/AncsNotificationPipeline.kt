package com.watchbridge.notification

import android.app.NotificationManager
import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import com.watchbridge.ancs.AncsActionHandler
import com.watchbridge.ancs.AncsAttributeParser
import com.watchbridge.ancs.AncsConstants
import com.watchbridge.ancs.AncsNotificationEvent
import com.watchbridge.ancs.AncsSessionManager
import com.watchbridge.ble.BleConnectionManager
import com.watchbridge.filter.NotificationFilter
import com.watchbridge.service.PhoneSwitch
import com.watchbridge.settings.SettingsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap

/**
 * Orchestrates the full notification pipeline with filtering, DND respect,
 * and category-based settings.
 */
class AncsNotificationPipeline(
    private val context: Context,
    private val connectionManager: BleConnectionManager,
    private val sessionManager: AncsSessionManager,
    private val renderer: NotificationRenderer,
    private val callHandler: CallNotificationHandler,
    private val appNameResolver: AppNameResolver,
    private val appIconResolver: AppIconResolver,
    private val settings: SettingsManager,
    private val notificationFilter: NotificationFilter
) {

    companion object {
        private const val TAG = "AncsNotifPipeline"
        private const val REQUEST_DELAY_MS = 100L

        /** How long a first-time app's notification waits for its icon to download. */
        private const val ICON_WAIT_MS = 3000L

        /** Ask again if iOS hasn't answered an attribute request by then. */
        private const val ATTRIBUTE_TIMEOUT_MS = 4000L
        private const val MAX_ATTRIBUTE_RETRIES = 2

        /** What came in while the watch was away is caught up, back to this far. */
        private const val CATCH_UP_MS = 12 * 60 * 60 * 1000L
        private const val KEY_LAST_ONLINE = "last_online"
    }

    private enum class Decision { SHOW, QUIET, CATCH_UP, DROP }

    /** Notifications from before this connection: shown only if they came in while away. */
    private val catchUp = ConcurrentHashMap.newKeySet<UInt>()

    private val state = context.getSharedPreferences("notification_state", Context.MODE_PRIVATE)
    private var lastOnlineWritten = 0L

    /** The last moment the watch was surely getting the iPhone's notifications. */
    private fun markOnline() {
        val now = System.currentTimeMillis()
        if (now - lastOnlineWritten < 30_000L) return
        lastOnlineWritten = now
        state.edit().putLong(KEY_LAST_ONLINE, now).apply()
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    // Unlimited: a burst of notifications (e.g. pre-existing ones on connect) must never be
    // dropped, or they'd never be requested
    private val attributeRequestQueue = Channel<AncsNotificationEvent>(Channel.UNLIMITED)
    private val pendingEvents = ConcurrentHashMap<UInt, AncsNotificationEvent>()

    /** UIDs whose attributes haven't arrived yet → retries used so far. */
    private val awaitingAttributes = ConcurrentHashMap<UInt, Int>()

    private val notificationManager =
        context.getSystemService(NotificationManager::class.java)

    fun start() {
        scope.launch {
            sessionManager.events.collect { event ->
                handleEvent(event)
            }
        }

        scope.launch {
            for (event in attributeRequestQueue) {
                requestAttributes(event)
                delay(REQUEST_DELAY_MS)
            }
        }

        // While connected the watch gets everything, so nothing before now needs catching up
        scope.launch {
            while (true) {
                if (connectionManager.connectionState.value == BleConnectionManager.ConnectionState.READY) markOnline()
                delay(60_000L)
            }
        }

        NotificationActionReceiver.onAction = { uid, actionId ->
            performAction(uid, actionId)
        }

        Log.i(TAG, "Notification pipeline started")
    }

    fun handleDataSourceResponse(result: Any?) {
        when (result) {
            is AncsAttributeParser.NotificationAttributes -> {
                onNotificationAttributesReceived(result)
            }
            is AncsAttributeParser.AppAttributes -> {
                onAppAttributesReceived(result)
            }
        }
    }

    private fun handleEvent(event: AncsNotificationEvent) {
        when {
            event.isAdded || event.isModified -> {
                val decision = decide(event)
                if (decision == Decision.DROP) {
                    Log.d(TAG, "Filtered out: uid=${event.notificationUid} cat=${event.categoryName}")
                    return
                }
                if (!event.isPreExisting) markOnline()
                if (decision == Decision.CATCH_UP) catchUp += event.notificationUid
                // Quiet ones carry the silent flag: the watch shows them without vibrating
                val shown = if (decision == Decision.SHOW) event else event.copy(
                    eventFlags = (event.eventFlags.toInt() or AncsConstants.EVENT_FLAG_SILENT.toInt()).toByte()
                )

                // Nothing is shown until the content arrives (usually well under a second):
                // a "Loading..." placeholder could get stuck if the content never came.
                pendingEvents[shown.notificationUid] = shown
                awaitingAttributes[shown.notificationUid] = 0
                attributeRequestQueue.trySend(shown)
            }
            event.isRemoved -> {
                pendingEvents.remove(event.notificationUid)
                awaitingAttributes.remove(event.notificationUid)
                renderer.cancelNotification(event.notificationUid)

                when (event.categoryId) {
                    AncsConstants.CATEGORY_INCOMING_CALL -> callHandler.cancelIncomingCall()
                    AncsConstants.CATEGORY_ACTIVE_CALL -> callHandler.cancelActiveCall()
                }
            }
        }
    }

    /**
     * Whether and how to show a notification. Nothing the iPhone alerted about is lost: during
     * Do Not Disturb it's kept quietly, and what came in while the watch was away is caught up.
     */
    private fun decide(event: AncsNotificationEvent): Decision {
        // The watch is used with the Android phone: the iPhone stays connected but quiet
        if (PhoneSwitch.isAndroid(context)) return Decision.DROP
        if (!settings.isCategoryEnabled(event.categoryId)) return Decision.DROP
        // Muted on the iPhone: only if chosen, and then without vibrating
        if (event.isSilent && !settings.showSilent.value) return Decision.DROP

        val isCall = callHandler.isCallCategory(event.categoryId)
        // A call ringing or going on as the watch connects is still that call
        if (event.isPreExisting && !isCall) {
            return if (settings.showPreExisting.value) Decision.QUIET else Decision.CATCH_UP
        }
        // Calls always come through; everything else waits quietly on the watch
        if (settings.respectDnd.value && isDndActive() && event.categoryId != AncsConstants.CATEGORY_INCOMING_CALL) {
            return Decision.QUIET
        }
        return if (event.isSilent) Decision.QUIET else Decision.SHOW
    }

    /** Came in while the watch was away (not long ago, and after it last heard from the iPhone). */
    private fun cameWhileAway(attrs: AncsAttributeParser.NotificationAttributes): Boolean {
        val time = attrs.timestampMillis ?: return false
        val lastOnline = state.getLong(KEY_LAST_ONLINE, 0L)
        if (lastOnline == 0L) return false
        return time > lastOnline - 60_000L && System.currentTimeMillis() - time < CATCH_UP_MS
    }

    private fun isDndActive(): Boolean {
        val filter = notificationManager.currentInterruptionFilter
        return filter == NotificationManager.INTERRUPTION_FILTER_NONE ||
            filter == NotificationManager.INTERRUPTION_FILTER_ALARMS
    }

    private fun requestAttributes(event: AncsNotificationEvent) {
        val command = AncsActionHandler.buildGetNotificationAttributes(
            notificationUid = event.notificationUid
        )
        connectionManager.writeControlPoint(command)
        Log.d(TAG, "Requested attributes for uid=${event.notificationUid}")

        // A lost or garbled response would mean the notification never shows up: ask again
        scope.launch {
            delay(ATTRIBUTE_TIMEOUT_MS)
            val uid = event.notificationUid
            // Removed, superseded by a newer event, or already rendered
            if (pendingEvents[uid] !== event) return@launch
            val retries = awaitingAttributes[uid] ?: return@launch

            if (retries < MAX_ATTRIBUTE_RETRIES) {
                Log.w(TAG, "No attributes for uid=$uid after ${ATTRIBUTE_TIMEOUT_MS}ms, retrying")
                awaitingAttributes[uid] = retries + 1
                attributeRequestQueue.trySend(event)
            } else {
                Log.e(TAG, "Giving up on attributes for uid=$uid")
                awaitingAttributes.remove(uid)
                if (!pendingEvents.remove(uid, event)) return@launch
                // Without its time there's no telling whether it's new
                if (catchUp.remove(uid)) return@launch
                when (event.categoryId) {
                    AncsConstants.CATEGORY_INCOMING_CALL -> callHandler.showIncomingCall(event, null)
                    AncsConstants.CATEGORY_ACTIVE_CALL -> callHandler.showActiveCall(event, null)
                    else -> renderer.showUnavailableNotification(event)
                }
            }
        }
    }

    private fun onNotificationAttributesReceived(attrs: AncsAttributeParser.NotificationAttributes) {
        awaitingAttributes.remove(attrs.notificationUid)
        val event = pendingEvents[attrs.notificationUid]
        if (event == null) {
            Log.w(TAG, "Received attributes for unknown uid=${attrs.notificationUid}")
            return
        }
        if (catchUp.remove(attrs.notificationUid) && !cameWhileAway(attrs)) {
            pendingEvents.remove(attrs.notificationUid)
            return
        }

        val appId = attrs.appIdentifier
        val appDisplayName = if (appId != null) {
            if (appNameResolver.needsRequest(appId)) {
                appNameResolver.markPending(appId)
                val cmd = AncsActionHandler.buildGetAppAttributes(appId)
                connectionManager.writeControlPoint(cmd)
            }
            appNameResolver.getDisplayName(appId)
        } else null

        if (callHandler.isCallCategory(event.categoryId)) {
            when (event.categoryId) {
                AncsConstants.CATEGORY_INCOMING_CALL ->
                    callHandler.showIncomingCall(event, attrs)
                AncsConstants.CATEGORY_ACTIVE_CALL ->
                    callHandler.showActiveCall(event, attrs)
            }
            pendingEvents.remove(attrs.notificationUid)
            Log.d(TAG, "Rendered call uid=${attrs.notificationUid}: ${attrs.title}")
            return
        }

        if (appId != null && settings.isAppMuted(appId)) {
            pendingEvents.remove(attrs.notificationUid)
            return
        }

        // Fork: NotificationFilter (allowlist/blocklist/regex)
        val filterDecision = notificationFilter.decide(
            appBundleId = appId ?: "",
            categoryId = event.categoryId,
            title = attrs.title,
            body = attrs.message
        )
        if (filterDecision is NotificationFilter.Decision.Block) {
            Log.d(TAG, "Filtered by NotificationFilter: ${filterDecision.reason}")
            pendingEvents.remove(attrs.notificationUid)
            return
        }

        scope.launch {
            val appIcon = appId?.let { resolveAppIcon(it) }

            // iOS may have removed or modified the notification while we waited for the icon
            if (!pendingEvents.remove(attrs.notificationUid, event)) return@launch

            renderer.showFullNotification(event, attrs, appDisplayName, appIcon)
            Log.d(TAG, "Rendered notification uid=${attrs.notificationUid}: ${attrs.title}")
        }
    }

    /**
     * Cached icons come back immediately. An app we haven't seen before gets a short grace
     * period to download; if that runs out we show the notification without an icon and the
     * download keeps going in the background for next time.
     */
    private suspend fun resolveAppIcon(appId: String): Bitmap? =
        withTimeoutOrNull(ICON_WAIT_MS) { appIconResolver.getIcon(appId) }

    private fun onAppAttributesReceived(attrs: AncsAttributeParser.AppAttributes) {
        val displayName = attrs.displayName
        if (displayName != null) {
            appNameResolver.cacheAppName(attrs.appIdentifier, displayName)
            Log.d(TAG, "Resolved app: ${attrs.appIdentifier} -> $displayName")
        }
    }

    private fun performAction(notificationUid: UInt, actionId: Byte) {
        val command = AncsActionHandler.buildPerformAction(notificationUid, actionId)
        connectionManager.writeControlPoint(command)
        Log.i(TAG, "Performed action $actionId on uid=$notificationUid")
    }

    /**
     * Notifications stay on the watch until the user clears them (here or on the iPhone),
     * even while the iPhone is out of range. Only call screens go: their state is unknown now.
     */
    fun onDisconnected() {
        pendingEvents.clear()
        awaitingAttributes.clear()
        catchUp.clear()
        // From here on the watch is away: what comes in now is caught up on reconnecting
        lastOnlineWritten = 0L
        markOnline()
        callHandler.cancelIncomingCall()
        callHandler.cancelActiveCall()
    }
}
