/*
 * NotificationFilter.kt
 * Galaxios Fork — Phase B: Watch-side Notification Filtering
 *
 * Adds an allowlist/blocklist + regex filter layer on the watch itself.
 * This runs after ANCS delivery but before the notification is rendered,
 * giving the user fine-grained control over what reaches their wrist
 * without requiring iPhone-side changes.
 *
 * Place in: app/src/main/java/com/watchbridge/filter/NotificationFilter.kt
 */

package com.watchbridge.filter

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import com.watchbridge.ancs.AncsAttributeParser
import com.watchbridge.ancs.AncsConstants
import com.watchbridge.settings.SettingsManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/**
 * Filters notifications on the watch using three mechanisms:
 * 1. Category allowlist (which ANCS categories to show)
 * 2. App package allowlist/blocklist (iPhone bundle IDs)
 * 3. Regex patterns on title/body content
 *
 * Designed to be fast: decisions are O(1) for allowlist/blocklist,
 * regex is compiled once and cached.
 */
class NotificationFilter(
    private val context: Context,
    private val settings: SettingsManager
) {

    companion object {
        private const val TAG = "NotificationFilter"
        private const val PREFS_NAME = "notification_filter"
        private const val KEY_ALLOWLIST = "allowlist_apps"
        private const val KEY_BLOCKLIST = "blocklist_apps"
        private const val KEY_REGEX_PATTERNS = "regex_patterns"
        private const val KEY_FILTER_MODE = "filter_mode" // 0 = allowlist, 1 = blocklist
        private const val KEY_REGEX_ENABLED = "regex_enabled"
    }

    /** Filter mode: allowlist (only listed apps) or blocklist (all except listed) */
    enum class FilterMode {
        ALLOWLIST, // Only apps in allowlist show notifications
        BLOCKLIST  // All apps show except those in blocklist
    }

    /** Result of a filter decision */
    sealed class Decision {
        data class Allow(val reason: String) : Decision()
        data class Block(val reason: String) : Decision()
    }

    private val prefs: SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // Observable state for UI
    private val _mode = MutableStateFlow<FilterMode>(
        if (prefs.getInt(KEY_FILTER_MODE, 0) == 0) FilterMode.ALLOWLIST else FilterMode.BLOCKLIST
    )
    val mode: StateFlow<FilterMode> = _mode.asStateFlow()

    private val _allowlist = MutableStateFlow<String>(
        prefs.getString(KEY_ALLOWLIST, "")
    )
    val allowlist: StateFlow<String> = _allowlist.asStateFlow()

    private val _blocklist = MutableStateFlow<String>(
        prefs.getString(KEY_BLOCKLIST, "")
    )
    val blocklist: StateFlow<String> = _blocklist.asStateFlow()

    private val _regexPatterns = MutableStateFlow<String>(
        prefs.getString(KEY_REGEX_PATTERNS, "")
    )
    val regexPatterns: StateFlow<String> = _regexPatterns.asStateFlow()

    private val _regexEnabled = MutableStateFlow<Boolean>(
        prefs.getBoolean(KEY_REGEX_ENABLED, false)
    )
    val regexEnabled: StateFlow<Boolean> = _regexEnabled.asStateFlow()

    // Compiled regex cache
    private val regexCache = ConcurrentHashMap<String, Pattern>()

    init {
        // Ensure defaults
        if (!_allowlist.value.isNullOrBlank()) _allowlist.value
        if (!_blocklist.value.isNullOrBlank()) _blocklist.value
    }

    /**
     * Decide whether a notification should be shown.
     * Called from AncsNotificationPipeline after attributes arrive.
     */
    fun decide(
        appBundleId: String,
        categoryId: Byte,
        title: String?,
        body: String?
    ): Decision {
        // 1. Check category-level setting (from SettingsManager)
        if (!settings.isCategoryEnabled(categoryId)) {
            return Decision.Block("Category ${categoryName(categoryId)} disabled")
        }

        // 2. Check app-level allowlist/blocklist
        val appDecision = checkAppList(appBundleId)
        if (appDecision is Decision.Block) return appDecision

        // 3. Check regex patterns (if enabled)
        if (_regexEnabled.value) {
            val regexDecision = checkRegex(title, body)
            if (regexDecision is Decision.Block) return regexDecision
        }

        // 4. Allow by default
        return Decision.Allow("Passed all filters")
    }

    private fun checkAppList(appBundleId: String): Decision {
        val allowlistSet = parsePackageList(_allowlist.value)
        val blocklistSet = parsePackageList(_blocklist.value)

        return when (_mode.value) {
            FilterMode.ALLOWLIST -> {
                if (allowlistSet.contains(appBundleId)) {
                    Decision.Allow("App in allowlist")
                } else {
                    Decision.Block("App not in allowlist (mode=allowlist)")
                }
            }
            FilterMode.BLOCKLIST -> {
                if (blocklistSet.contains(appBundleId)) {
                    Decision.Block("App in blocklist")
                } else {
                    Decision.Allow("App not in blocklist")
                }
            }
        }
    }

    private fun checkRegex(title: String?, body: String?): Decision {
        val patterns = parseRegexPatterns(_regexPatterns.value)
        if (patterns.isEmpty()) return Decision.Allow("No regex patterns")

        val text = "${title ?: ""} ${body ?: ""}".trim()
        if (text.isBlank()) return Decision.Allow("No text to match")

        for ((patternStr, pattern) in patterns) {
            if (pattern.matcher(text).find()) {
                return Decision.Block("Matched regex: $patternStr")
            }
        }
        return Decision.Allow("No regex matched")
    }

    /** Parse comma-separated package list into a set */
    private fun parsePackageList(raw: String): Set<String> =
        raw.split(",")
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .toSet()

    /** Parse newline-separated regex patterns, returning (raw, compiled) pairs */
    private fun parseRegexPatterns(raw: String): List<Pair<String, Pattern>> =
        raw.lines()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .mapNotNull { patternStr ->
                try {
                    val pattern = regexCache.getOrPut(patternStr) {
                        Pattern.compile(patternStr, Pattern.CASE_INSENSITIVE)
                    }
                    patternStr to pattern
                } catch (e: PatternSyntaxException) {
                    Log.w(TAG, "Invalid regex pattern '$patternStr': ${e.message}")
                    null
                }
            }

    // Public mutators for UI

    fun setMode(newMode: FilterMode) {
        prefs.edit().putInt(KEY_FILTER_MODE, if (newMode == FilterMode.ALLOWLIST) 0 else 1).apply()
        _mode.value = newMode
    }

    fun setAllowlist(raw: String) {
        prefs.edit().putString(KEY_ALLOWLIST, raw).apply()
        _allowlist.value = raw
    }

    fun setBlocklist(raw: String) {
        prefs.edit().putString(KEY_BLOCKLIST, raw).apply()
        _blocklist.value = raw
    }

    fun setRegexPatterns(raw: String) {
        prefs.edit().putString(KEY_REGEX_PATTERNS, raw).apply()
        _regexPatterns.value = raw
        // Clear cache for removed patterns
        val newPatterns = parseRegexPatterns(raw).map { it.first }.toSet()
        regexCache.keys.removeIf { it !in newPatterns }
    }

    fun setRegexEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_REGEX_ENABLED, enabled).apply()
        _regexEnabled.value = enabled
    }

    /** Convenience: add a single app to allowlist */
    fun addToAllowlist(bundleId: String) {
        val set = parsePackageList(_allowlist.value) + bundleId.lowercase()
        setAllowlist(set.joinToString(","))
    }

    /** Convenience: remove a single app from allowlist */
    fun removeFromAllowlist(bundleId: String) {
        val set = parsePackageList(_allowlist.value) - bundleId.lowercase()
        setAllowlist(set.joinToString(","))
    }

    /** Convenience: add a single app to blocklist */
    fun addToBlocklist(bundleId: String) {
        val set = parsePackageList(_blocklist.value) + bundleId.lowercase()
        setBlocklist(set.joinToString(","))
    }

    /** Convenience: remove a single app from blocklist */
    fun removeFromBlocklist(bundleId: String) {
        val set = parsePackageList(_blocklist.value) - bundleId.lowercase()
        setBlocklist(set.joinToString(","))
    }

    /** Get human-readable category name for logging */
    private fun categoryName(cat: Byte): String = when (cat) {
        AncsConstants.CATEGORY_OTHER -> "Other"
        AncsConstants.CATEGORY_INCOMING_CALL -> "Incoming Call"
        AncsConstants.CATEGORY_MISSED_CALL -> "Missed Call"
        AncsConstants.CATEGORY_VOICEMAIL -> "Voicemail"
        AncsConstants.CATEGORY_SOCIAL -> "Social"
        AncsConstants.CATEGORY_SCHEDULE -> "Schedule"
        AncsConstants.CATEGORY_EMAIL -> "Email"
        AncsConstants.CATEGORY_NEWS -> "News"
        AncsConstants.CATEGORY_HEALTH_AND_FITNESS -> "Health & Fitness"
        AncsConstants.CATEGORY_BUSINESS_AND_FINANCE -> "Business & Finance"
        AncsConstants.CATEGORY_LOCATION -> "Location"
        AncsConstants.CATEGORY_ENTERTAINMENT -> "Entertainment"
        else -> "Unknown($cat)"
    }

    /** Export current filter state for backup/debug */
    fun exportState(): Map<String, Any> = mapOf(
        "mode" to _mode.value.name,
        "allowlist" to _allowlist.value,
        "blocklist" to _blocklist.value,
        "regexPatterns" to _regexPatterns.value,
        "regexEnabled" to _regexEnabled.value
    )

    /** Import filter state from backup */
    fun importState(state: Map<String, Any>) {
        (state["mode"] as? String)?.let { setMode(FilterMode.valueOf(it)) }
        (state["allowlist"] as? String)?.let { setAllowlist(it) }
        (state["blocklist"] as? String)?.let { setBlocklist(it) }
        (state["regexPatterns"] as? String)?.let { setRegexPatterns(it) }
        (state["regexEnabled"] as? Boolean)?.let { setRegexEnabled(it) }
    }
}