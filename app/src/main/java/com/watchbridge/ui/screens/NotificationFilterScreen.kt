/*
 * NotificationFilterScreen.kt
 * Galaxios Fork — Phase B: Watch-side Filter Settings UI
 *
 * Compose screen for managing notification filters on the watch.
 * Accessible from Settings → Notification Filters.
 *
 * Place in: app/src/main/java/com/watchbridge/ui/screens/NotificationFilterScreen.kt
 */

package com.watchbridge.ui.screens

import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.Typography
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.ListAlt
import androidx.compose.material.icons.filled.Rule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.watchbridge.R
import com.watchbridge.filter.NotificationFilter
import com.watchbridge.filter.NotificationFilter.FilterMode
import com.watchbridge.settings.SettingsManager
import com.watchbridge.ui.theme.WatchBridgeTheme
import kotlinx.coroutines.flow.collectAsStateWithLifecycle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NotificationFilterScreen(
    onBack: () -> Unit,
    settings: SettingsManager,
    filter: NotificationFilter
) {
    val context = LocalContext.current
    val mode by filter.mode.collectAsStateWithLifecycle()
    val allowlist by filter.allowlist.collectAsStateWithLifecycle()
    val blocklist by filter.blocklist.collectAsStateWithLifecycle()
    val regexPatterns by filter.regexPatterns.collectAsStateWithLifecycle()
    val regexEnabled by filter.regexEnabled.collectAsStateWithLifecycle()

    var showAddDialog by remember { mutableStateOf(false) }
    var newPackageInput by remember { mutableStateOf("") }
    var editingList by remember { mutableStateOf<ListType?>(null) }
    var regexInput by remember { mutableStateOf(regexPatterns) }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Top
    ) {
        TopAppBar(
            title = { Text("Notification Filters", fontWeight = FontWeight.Medium) },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Back")
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = androidx.compose.ui.graphics.Color.Transparent
            )
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Mode selector
            item { FilterModeCard(mode = mode, onChange = { filter.setMode(it) }) }

            // Allowlist / Blocklist
            item {
                PackageListCard(
                    title = if (mode == FilterMode.ALLOWLIST) "Allowlist" else "Blocklist",
                    icon = if (mode == FilterMode.ALLOWLIST) Icons.Default.ListAlt else Icons.Default.Rule,
                    packages = parsePackageList(if (mode == FilterMode.ALLOWLIST) allowlist else blocklist),
                    onAdd = {
                        editingList = if (mode == FilterMode.ALLOWLIST) ListType.ALLOWLIST else ListType.BLOCKLIST
                        newPackageInput = ""
                        showAddDialog = true
                    },
                    onRemove = { pkg ->
                        if (mode == FilterMode.ALLOWLIST) filter.removeFromAllowlist(pkg)
                        else filter.removeFromBlocklist(pkg)
                    },
                    onEdit = {
                        editingList = if (mode == FilterMode.ALLOWLIST) ListType.ALLOWLIST else ListType.BLOCKLIST
                        showAddDialog = true
                    }
                )
            }

            // Regex patterns
            item {
                RegexCard(
                    patterns = regexPatterns,
                    enabled = regexEnabled,
                    onEnabledChange = { filter.setRegexEnabled(it) },
                    onPatternsChange = { regexInput = it },
                    onSave = { filter.setRegexPatterns(regexInput) }
                )
            }

            // Quick actions
            item {
                QuickActionsCard(
                    settings = settings,
                    onReset = {
                        filter.setAllowlist("")
                        filter.setBlocklist("")
                        filter.setRegexPatterns("")
                        filter.setRegexEnabled(false)
                        filter.setMode(FilterMode.BLOCKLIST)
                    }
                )
            }
        }
    }

    // Add package dialog
    if (showAddDialog) {
        AddPackageDialog(
            onDismiss = { showAddDialog = false },
            onAdd = { pkg ->
                if (editingList == ListType.ALLOWLIST) filter.addToAllowlist(pkg)
                else if (editingList == ListType.BLOCKLIST) filter.addToBlocklist(pkg)
                showAddDialog = false
            },
            title = "Add to ${if (editingList == ListType.ALLOWLIST) "Allowlist" else "Blocklist"}",
            hint = "e.g., com.apple.MobileSMS"
        )
    }
}

@Composable
private fun FilterModeCard(
    mode: FilterMode,
    onChange: (FilterMode) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = androidx.compose.foundation.layout.CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.FilterList, contentDescription = null, tint = androidx.compose.ui.graphics.Color.Unspecified)
                    androidx.compose.foundation.layout.Spacer(modifier = Modifier.padding(start = 12.dp))
                    Text("Filter Mode", style = Typography.titleMedium)
                }
            }
            androidx.compose.foundation.layout.Spacer(modifier = Modifier.padding(top = 12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ModeButton(
                    label = "Allowlist",
                    description = "Only listed apps notify",
                    selected = mode == FilterMode.ALLOWLIST,
                    onClick = { onChange(FilterMode.ALLOWLIST) }
                )
                ModeButton(
                    label = "Blocklist",
                    description = "All apps except listed",
                    selected = mode == FilterMode.BLOCKLIST,
                    onClick = { onChange(FilterMode.BLOCKLIST) }
                )
            }
        }
    }
}

@Composable
private fun ModeButton(
    label: String,
    description: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = if (selected) {
        androidx.compose.material3.ButtonDefaults.filledButtonColors(
            containerColor = androidx.compose.ui.graphics.Color(0xFF338CED),
            contentColor = androidx.compose.ui.graphics.Color.White
        )
    } else {
        androidx.compose.material3.ButtonDefaults.outlinedButtonColors(
            containerColor = androidx.compose.ui.graphics.Color.Transparent,
            contentColor = androidx.compose.ui.graphics.Color.Unspecified
        )
    }
    Button(
        onClick = onClick,
        modifier = Modifier.weight(1f),
        colors = colors
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = Typography.labelLarge)
            Text(description, fontSize = 11.sp, style = Typography.bodySmall)
        }
    }
}

@Composable
private fun PackageListCard(
    title: String,
    icon: androidx.compose.material.icons.filled.Icon,
    packages: List<String>,
    onAdd: () -> Unit,
    onRemove: (String) -> Unit,
    onEdit: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = androidx.compose.foundation.layout.CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, contentDescription = null)
                    androidx.compose.foundation.layout.Spacer(modifier = Modifier.padding(start = 12.dp))
                    Text(title, style = Typography.titleMedium)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    IconButton(onClick = onEdit) {
                        Icon(Icons.Default.Edit, contentDescription = "Edit list")
                    }
                    IconButton(onClick = onAdd) {
                        Icon(Icons.Default.Add, contentDescription = "Add package")
                    }
                }
            }
            if (packages.isEmpty()) {
                Text("No packages — tap + to add", style = Typography.bodyMedium, color = androidx.compose.ui.graphics.Color.Gray)
            } else {
                androidx.compose.foundation.layout.Spacer(modifier = Modifier.padding(top = 8.dp))
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    packages.forEach { pkg ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(pkg, style = Typography.bodyMedium, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                            IconButton(onClick = { onRemove(pkg) }) {
                                Icon(Icons.Default.Delete, contentDescription = "Remove $pkg", tint = androidx.compose.ui.graphics.Color.Red)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RegexCard(
    patterns: String,
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    onPatternsChange: (String) -> Unit,
    onSave: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = androidx.compose.foundation.layout.CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Settings, contentDescription = null)
                    androidx.compose.foundation.layout.Spacer(modifier = Modifier.padding(start = 12.dp))
                    Text("Content Filters (Regex)", style = Typography.titleMedium)
                }
                androidx.compose.material3.Switch(
                    checked = enabled,
                    onCheckedChange = onEnabledChange
                )
            }
            if (enabled) {
                androidx.compose.foundation.layout.Spacer(modifier = Modifier.padding(top = 8.dp))
                androidx.compose.material3.TextField(
                    value = patterns,
                    onValueChange = onPatternsChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("One regex per line") },
                    placeholder = { Text("e.g., .*spam.*\n.*promo.*") },
                    minLines = 3,
                    maxLines = 6,
                    singleLine = false
                )
                androidx.compose.foundation.layout.Spacer(modifier = Modifier.padding(top = 8.dp))
                Button(onClick = onSave) {
                    Text("Save Patterns")
                }
                Text("Case-insensitive. Matches title or body.", style = Typography.bodySmall, color = androidx.compose.ui.graphics.Color.Gray)
            }
        }
    }
}

@Composable
private fun QuickActionsCard(
    settings: SettingsManager,
    onReset: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = androidx.compose.foundation.layout.CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Quick Actions", style = Typography.titleMedium)
            androidx.compose.foundation.layout.Spacer(modifier = Modifier.padding(top = 12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = onReset,
                    modifier = Modifier.weight(1f),
                    colors = androidx.compose.material3.ButtonDefaults.filledButtonColors(
                        containerColor = androidx.compose.ui.graphics.Color(0xFFEB6263)
                    )
                ) {
                    Text("Reset All Filters")
                }
                Button(
                    onClick = {
                        // Open category settings (already exists in SettingsScreen)
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Category Filters")
                }
            }
        }
    }
}

@Composable
private fun AddPackageDialog(
    onDismiss: () -> Unit,
    onAdd: (String) -> Unit,
    title: String,
    hint: String
) {
    var input by remember { mutableStateOf("") }
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier.padding(16.dp).fillMaxWidth(),
            elevation = 8.dp
        ) {
            Column(modifier = Modifier.padding(24.dp)) {
                Text(title, style = Typography.titleMedium)
                androidx.compose.foundation.layout.Spacer(modifier = Modifier.padding(top = 16.dp))
                androidx.compose.material3.TextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text(hint) },
                    singleLine = true
                )
                androidx.compose.foundation.layout.Spacer(modifier = Modifier.padding(top = 16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    horizontalAlignment = Alignment.End
                ) {
                    Button(onClick = onDismiss) {
                        Text("Cancel")
                    }
                    Button(onClick = {
                        if (input.isNotBlank()) onAdd(input.trim().lowercase())
                    }, colors = androidx.compose.material3.ButtonDefaults.filledButtonColors(
                        containerColor = androidx.compose.ui.graphics.Color(0xFF338CED)
                    )) {
                        Text("Add")
                    }
                }
            }
        }
    }
}

private fun parsePackageList(raw: String): List<String> =
    raw.split(",")
        .map { it.trim().lowercase() }
        .filter { it.isNotBlank() }
        .sorted()