package com.watchbridge.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.material.Text
import com.watchbridge.R
import com.watchbridge.ancs.AncsConstants
import com.watchbridge.call.WatchCalls
import com.watchbridge.notification.AppNameResolver
import com.watchbridge.notification.NotificationIcons
import com.watchbridge.phone.PhoneLink
import com.watchbridge.phone.WatchCalendar
import com.watchbridge.phone.WatchContacts
import com.watchbridge.phone.WatchSettings
import kotlin.concurrent.thread
import com.watchbridge.filter.NotificationFilter
import com.watchbridge.settings.SettingsManager
import com.watchbridge.ui.components.Footnote
import com.watchbridge.ui.components.NavigationRow
import com.watchbridge.ui.components.SectionHeader
import com.watchbridge.ui.components.SwitchRow
import com.watchbridge.ui.components.WatchList
import com.watchbridge.ui.screens.NotificationFilterScreen
import com.watchbridge.ui.theme.SystemColors
import com.watchbridge.update.AppUpdater
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

/** The pages of Settings: short lists instead of one long one. */
private enum class Page(val title: String) { MAIN("Settings"), NOTIFICATIONS("Notifications"), FILTERS("Notification Filters"), APPS("Apps"), ALERTS("Alerts") }

@Composable
fun SettingsScreen(settings: SettingsManager) {
    var page by rememberSaveable { mutableStateOf(Page.MAIN) }
    BackHandler(page != Page.MAIN) { page = if (page == Page.APPS) Page.NOTIFICATIONS else Page.MAIN }
    // Every page starts at its top
    key(page) {
        when (page) {
            Page.MAIN -> MainSettings(settings) { page = it }
            Page.NOTIFICATIONS -> NotificationSettings(settings) { page = Page.FILTERS }
            Page.FILTERS -> FilterSettings(settings)
            Page.APPS -> AppSettings(settings)
            Page.ALERTS -> AlertSettings(settings)
        }
    }
}

@Composable
private fun MainSettings(settings: SettingsManager, onOpen: (Page) -> Unit) {
    val callsOnWatch by settings.callsOnWatch.collectAsState()
    val showPhoneInfo by settings.showPhoneInfo.collectAsState()
    val context = LocalContext.current
    // Turning "Calls on Watch" on needs the phone permissions first
    val callPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results -> settings.setCallsOnWatch(results.values.all { it }) }
    // The iPhone's contacts and calendar in the watch's own apps
    var contactsOn by remember { mutableStateOf(WatchContacts.isOn(context)) }
    var calendarOn by remember { mutableStateOf(WatchCalendar.isOn(context)) }
    var hidesIcon by remember { mutableStateOf(WatchSettings.hidesDisconnectedIcon(context)) }
    val contactsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        contactsOn = results.values.all { it }
        if (contactsOn) thread { WatchContacts.setOn(context, true) }
    }
    val calendarLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        calendarOn = results.values.all { it }
        if (calendarOn) {
            WatchCalendar.setOn(context, true)
            PhoneLink.refreshAgenda()
        }
    }
    val updateState by AppUpdater.state.collectAsState()
    var canInstall by remember { mutableStateOf(AppUpdater.canInstallUpdates(context)) }
    var showAdbHint by remember { mutableStateOf(false) }
    val openInstallSettings = {
        if (!AppUpdater.openInstallPermissionSettings(context)) showAdbHint = true
    }

    // Check once when Settings opens, so an available update shows up right away
    LaunchedEffect(Unit) {
        if (AppUpdater.state.value == AppUpdater.State.Idle) AppUpdater.checkForUpdate(context)
    }
    // Back from the system "Install unknown apps" screen: refresh, and continue a waiting update
    LifecycleResumeEffect(Unit) {
        canInstall = AppUpdater.canInstallUpdates(context)
        val waiting = AppUpdater.state.value as? AppUpdater.State.NeedsInstallPermission
        if (waiting != null && canInstall) AppUpdater.downloadAndInstall(context, waiting.release)
        onPauseOrDispose { }
    }

    WatchList(Page.MAIN.title) {
        item {
            NavigationRow("Notifications", R.drawable.ic_notif_other, SystemColors.Red) { onOpen(Page.NOTIFICATIONS) }
        }
        item {
            NavigationRow("Notification Filters", R.drawable.ic_filter_list, SystemColors.Purple) { onOpen(Page.FILTERS) }
        }
        item { NavigationRow("Alerts", R.drawable.ic_flash, SystemColors.Orange) { onOpen(Page.ALERTS) } }
        item {
            SwitchRow(
                "Calls on Watch", callsOnWatch && WatchCalls.hasPermissions(context),
                "Talk on the watch when it's your iPhone's Bluetooth audio"
            ) { enable ->
                if (enable && !WatchCalls.hasPermissions(context)) callPermissionLauncher.launch(WatchCalls.PERMISSIONS)
                else settings.setCallsOnWatch(enable)
            }
        }
        if (callsOnWatch) item {
            Footnote("Connect the watch for call audio once: on your iPhone, Settings → Bluetooth → tap this watch")
        }
        item {
            SwitchRow("iPhone on Tile", showPhoneInfo, "Its name and battery on the connection tile") {
                settings.setShowPhoneInfo(it)
            }
        }
        if (WatchSettings.canWriteSecure(context)) item {
            SwitchRow("Hide \u201CNo Phone\u201D Icon", hidesIcon, "Samsung shows it without an Android phone") { on ->
                hidesIcon = on
                WatchSettings.setHidesDisconnectedIcon(context, on)
            }
        }
        item {
            SwitchRow("Contacts on Watch", contactsOn, "Your iPhone's contacts in the watch's Contacts and Phone") { on ->
                if (on && !WatchContacts.isAllowed(context)) contactsLauncher.launch(WatchContacts.permissions)
                else {
                    contactsOn = on
                    thread { WatchContacts.setOn(context, on) }
                }
            }
        }
        item {
            SwitchRow("Calendar on Watch", calendarOn, "Your iPhone's next two weeks in the watch's Calendar") { on ->
                if (on && !WatchCalendar.isAllowed(context)) calendarLauncher.launch(WatchCalendar.permissions)
                else {
                    calendarOn = on
                    thread { WatchCalendar.setOn(context, on) }
                    if (on) PhoneLink.refreshAgenda()
                }
            }
        }

        if (AppUpdater.ENABLED) {
            item { SectionHeader("Software Update") }
            item {
                UpdateRow(
                    updateState, remember { AppUpdater.installedVersion(context) },
                    onCheck = { AppUpdater.checkForUpdate(context) },
                    onInstall = { AppUpdater.downloadAndInstall(context, it) },
                    onAllowInstalls = openInstallSettings
                )
            }
            (updateState as? AppUpdater.State.Failed)?.let { failed -> item { Footnote(failed.message) } }
            if (!canInstall) item {
                NavigationRow(
                    "Allow Updates", R.drawable.ic_install_apps, SystemColors.Blue, "So Galaxios can install them",
                    onClick = openInstallSettings
                )
            }
            if (showAdbHint && !canInstall) item {
                Footnote(
                    "This watch has no screen for it. Allow it once from a computer:\n" +
                        AppUpdater.installPermissionAdbCommand(context)
                )
            }
        }
    }
}

@Composable
private fun FilterSettings(settings: SettingsManager) {
    // NotificationFilter is a class that needs a context; we get it from the service
    // For now, show a placeholder that explains the feature
    val context = LocalContext.current
    val filter = NotificationFilter(context, settings)
    NotificationFilterScreen(
        onBack = { },
        settings = settings,
        filter = filter
    )
}

@Composable
private fun AlertSettings(settings: SettingsManager) {
    val phoneBatteryAlert by settings.phoneBatteryAlert.collectAsState()
    val leftBehindAlert by settings.leftBehindAlert.collectAsState()
    WatchList(Page.ALERTS.title) {
        item {
            SwitchRow("iPhone Battery", phoneBatteryAlert, "A tap on the wrist below 20%") {
                settings.setPhoneBatteryAlert(it)
            }
        }
        item {
            SwitchRow("iPhone Left Behind", leftBehindAlert, "When it stays out of reach") {
                settings.setLeftBehindAlert(it)
            }
        }
        item {
            val context = androidx.compose.ui.platform.LocalContext.current
            var morning by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.watchbridge.phone.Morning.isOn(context)) }
            SwitchRow("Morning Summary", morning, "Weather, first event, sleep and a verse, when you wake") {
                com.watchbridge.phone.Morning.setOn(context, it)
                morning = it
            }
        }
    }
}

private val CATEGORIES = listOf(
    AncsConstants.CATEGORY_INCOMING_CALL to "Incoming Calls",
    AncsConstants.CATEGORY_MISSED_CALL to "Missed Calls",
    AncsConstants.CATEGORY_VOICEMAIL to "Voicemail",
    AncsConstants.CATEGORY_SOCIAL to "Social",
    AncsConstants.CATEGORY_SCHEDULE to "Schedule",
    AncsConstants.CATEGORY_EMAIL to "Email",
    AncsConstants.CATEGORY_NEWS to "News",
    AncsConstants.CATEGORY_HEALTH_AND_FITNESS to "Health & Fitness",
    AncsConstants.CATEGORY_BUSINESS_AND_FINANCE to "Business & Finance",
    AncsConstants.CATEGORY_LOCATION to "Location",
    AncsConstants.CATEGORY_ENTERTAINMENT to "Entertainment",
    AncsConstants.CATEGORY_OTHER to "Other"
)

@Composable
private fun NotificationSettings(settings: SettingsManager, onApps: () -> Unit) {
    val vibration by settings.vibrationEnabled.collectAsState()
    val respectDnd by settings.respectDnd.collectAsState()
    val showPreExisting by settings.showPreExisting.collectAsState()
    val showSilent by settings.showSilent.collectAsState()
    val muted by settings.mutedApps.collectAsState()
    val categories = settings.getAllCategoryFilters()
    WatchList(Page.NOTIFICATIONS.title) {
        item {
            NavigationRow(
                "Apps", R.drawable.ic_install_apps, SystemColors.Blue,
                if (muted.isEmpty()) "All on" else "${muted.size} off", onApps
            )
        }
        item {
            SwitchRow("Vibration", vibration, "Calls always vibrate") { settings.setVibrationEnabled(it) }
        }
        item {
            SwitchRow("Respect Do Not Disturb", respectDnd, "Only calls ring; the rest wait quietly") { settings.setRespectDnd(it) }
        }
        item {
            SwitchRow("Show Silent Ones", showSilent, "Muted on the iPhone; no vibration") { settings.setShowSilent(it) }
        }
        item {
            SwitchRow("Show Earlier Ones", showPreExisting, "All on the iPhone, not only those that came while away") {
                settings.setShowPreExisting(it)
            }
        }
        item { SectionHeader("Kinds") }
        items(CATEGORIES) { (category, name) ->
            SwitchRow(name, categories[category] ?: true, icon = NotificationIcons.iconForCategory(category)) {
                settings.setCategoryEnabled(category, it)
            }
        }
    }
}

/** One switch per iPhone app that has sent something, as in the Watch app's "Mirror iPhone Alerts From". */
@Composable
private fun AppSettings(settings: SettingsManager) {
    val context = LocalContext.current
    val muted by settings.mutedApps.collectAsState()
    val apps = remember { AppNameResolver.knownApps(context) }
    WatchList(Page.APPS.title) {
        if (apps.isEmpty()) item { Footnote("An app shows up here after its first notification.") }
        items(apps) { (id, name) ->
            SwitchRow(name, id !in muted) { settings.setAppMuted(id, !it) }
        }
    }
}

@Composable
private fun UpdateRow(
    state: AppUpdater.State,
    installedVersion: String,
    onCheck: () -> Unit,
    onInstall: (AppUpdater.Release) -> Unit,
    onAllowInstalls: () -> Unit
) {
    // label, detail, and what tapping does (null = busy, not tappable)
    val (label, detail, onClick) = when (state) {
        AppUpdater.State.Idle -> Triple("Check for Updates", "Version $installedVersion", onCheck)
        AppUpdater.State.Checking -> Triple("Checking…", "Version $installedVersion", null)
        is AppUpdater.State.UpToDate -> Triple("Up to Date", "Version $installedVersion", onCheck)
        is AppUpdater.State.Available -> Triple(
            "Update to ${state.release.version}",
            "${formatMegabytes(state.release.apkSizeBytes)} · tap to install",
            { onInstall(state.release) }
        )
        is AppUpdater.State.Downloading -> Triple(
            "Downloading ${(state.progress * 100).roundToInt()}%", "Version ${state.release.version}", null
        )
        AppUpdater.State.Installing -> Triple("Installing…", "Confirm on the next screen", null)
        is AppUpdater.State.NeedsInstallPermission ->
            Triple("Allow Updates", "Then the update continues", onAllowInstalls)
        is AppUpdater.State.Failed -> Triple(
            "Update Failed", "Tap to try again",
            state.release?.let { release -> { onInstall(release) } } ?: onCheck
        )
    }
    NavigationRow(
        label, R.drawable.ic_system_update,
        if (state is AppUpdater.State.Available) SystemColors.Green else SystemColors.Gray, detail
    ) { onClick?.invoke() }
}

private fun formatMegabytes(bytes: Long): String =
    if (bytes > 0) "%.1f MB".format(bytes / 1_048_576f) else "Unknown size"
