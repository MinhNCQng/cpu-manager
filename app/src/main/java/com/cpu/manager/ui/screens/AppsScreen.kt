package com.cpu.manager.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.cpu.manager.domain.model.AppRule
import com.cpu.manager.domain.model.AppSettings
import com.cpu.manager.ui.AppListItem
import com.cpu.manager.ui.CpuUiState

internal fun filterAndSortApps(
    apps: List<AppListItem>,
    rules: List<AppRule>,
    query: String,
): List<AppListItem> {
    val assignedPackages = rules.map { it.packageName }.toSet()
    val trimmedQuery = query.trim()
    val filtered = if (trimmedQuery.isEmpty()) {
        apps
    } else {
        apps.filter {
            it.label.contains(trimmedQuery, ignoreCase = true) ||
                it.packageName.contains(trimmedQuery, ignoreCase = true)
        }
    }
    return filtered.sortedWith(
        compareBy<AppListItem> { it.packageName !in assignedPackages }
            .thenBy { it.label.lowercase() },
    )
}

@Composable
fun AppsScreen(
    uiState: CpuUiState,
    settings: AppSettings,
    onTogglePerApp: (Boolean) -> Unit,
    onRefreshUsageAccess: () -> Unit,
    onAssignProfile: (packageName: String, label: String, profileId: String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var dialogTarget by remember { mutableStateOf<AppListItem?>(null) }

    LifecycleResumeEffect(Unit) {
        onRefreshUsageAccess()
        onPauseOrDispose { }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        // The monitor still runs if notifications are blocked; keep enabling regardless.
        onTogglePerApp(true)
    }

    val filteredApps = remember(uiState.launchableApps, uiState.appRules, query) {
        filterAndSortApps(uiState.launchableApps, uiState.appRules, query)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "per_app_toggle") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                ),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Per-app CPU profiles",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = "Switch the CPU profile automatically to match the app in the foreground.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = settings.perAppProfilesEnabled,
                            onCheckedChange = { checked ->
                                if (checked &&
                                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.POST_NOTIFICATIONS,
                                    ) != PackageManager.PERMISSION_GRANTED
                                ) {
                                    notificationPermissionLauncher.launch(
                                        Manifest.permission.POST_NOTIFICATIONS,
                                    )
                                } else {
                                    onTogglePerApp(checked)
                                }
                            },
                        )
                    }

                    if (settings.perAppProfilesEnabled) {
                        Spacer(Modifier.height(10.dp))
                        val foregroundLabel = uiState.foregroundPackage?.let { pkg ->
                            uiState.launchableApps.firstOrNull { it.packageName == pkg }?.label ?: pkg
                        }
                        Text(
                            text = buildString {
                                append(if (uiState.monitoringActive) "Monitor active" else "Monitor starting")
                                append(" · Foreground: ")
                                append(foregroundLabel ?: "unknown")
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = if (uiState.usageAccessGranted) {
                                "Usage Access granted · lightweight foreground detection active."
                            } else {
                                "Usage Access not granted · using root dumpsys fallback (slightly higher battery cost)."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (uiState.usageAccessGranted) {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.error
                            },
                        )
                        if (!uiState.usageAccessGranted) {
                            Spacer(Modifier.height(4.dp))
                            TextButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(
                                            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS),
                                        )
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp),
                            ) {
                                Text("Grant Usage Access")
                            }
                        }
                    }
                }
            }
        }

        item(key = "apps_search") {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("Search apps") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }

        items(filteredApps, key = { it.packageName }) { app ->
            val rule = uiState.appRules.firstOrNull { it.packageName == app.packageName }
            val assignedProfile = uiState.profiles.firstOrNull { it.id == rule?.profileId }
            AppRuleRow(
                app = app,
                assignedProfileName = assignedProfile?.name,
                onClick = { dialogTarget = app },
            )
        }

        if (filteredApps.isEmpty()) {
            item {
                Text(
                    text = if (uiState.launchableApps.isEmpty()) "Loading installed apps…" else "No matching apps.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(8.dp),
                )
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }

    dialogTarget?.let { target ->
        val currentRule = uiState.appRules.firstOrNull { it.packageName == target.packageName }
        AlertDialog(
            onDismissRequest = { dialogTarget = null },
            title = { Text(target.label) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = target.packageName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    ProfileOptionRow(
                        title = "Global default",
                        subtitle = "Use the active global profile",
                        selected = currentRule == null,
                        onClick = {
                            onAssignProfile(target.packageName, target.label, null)
                            dialogTarget = null
                        },
                    )
                    uiState.profiles.forEach { profile ->
                        ProfileOptionRow(
                            title = profile.name,
                            subtitle = profile.description,
                            selected = currentRule?.profileId == profile.id,
                            onClick = {
                                onAssignProfile(target.packageName, target.label, profile.id)
                                dialogTarget = null
                            },
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { dialogTarget = null }) {
                    Text("Close")
                }
            },
        )
    }
}

@Composable
private fun AppRuleRow(
    app: AppListItem,
    assignedProfileName: String?,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    val icon = remember(app.packageName) {
        runCatching {
            context.packageManager
                .getApplicationIcon(app.packageName)
                .toBitmap(96, 96)
                .asImageBitmap()
        }.getOrNull()
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        ),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                Image(
                    bitmap = icon,
                    contentDescription = null,
                    modifier = Modifier.size(40.dp),
                )
            } else {
                Box(
                    modifier = Modifier.size(40.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(app.label.take(1), style = MaterialTheme.typography.titleMedium)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = app.label,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
                Text(
                    text = app.packageName,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = assignedProfileName ?: "Global",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (assignedProfileName != null) FontWeight.SemiBold else FontWeight.Normal,
                color = if (assignedProfileName != null) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

@Composable
private fun ProfileOptionRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
