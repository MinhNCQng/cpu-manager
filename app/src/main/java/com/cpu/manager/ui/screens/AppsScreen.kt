package com.cpu.manager.ui.screens

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.LruCache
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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.cpu.manager.R
import com.cpu.manager.domain.model.AppRule
import com.cpu.manager.domain.model.AppSettings
import com.cpu.manager.ui.AppListItem
import com.cpu.manager.ui.AppsUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val ICON_CACHE_SIZE = 128
private const val ICON_SIZE_PX = 96

private val appIconCache = LruCache<String, ImageBitmap>(ICON_CACHE_SIZE)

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
    uiState: AppsUiState,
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
                                text = stringResource(R.string.per_app_profiles),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(
                                text = stringResource(R.string.per_app_profiles_desc),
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
                        val statusText = stringResource(
                            if (uiState.monitoringActive) R.string.monitor_active else R.string.monitor_starting,
                        )
                        val foregroundText = foregroundLabel ?: stringResource(R.string.foreground_unknown)
                        Text(
                            text = stringResource(
                                R.string.monitor_status_foreground,
                                statusText,
                                foregroundText,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(
                                if (uiState.usageAccessGranted) {
                                    R.string.usage_access_granted
                                } else {
                                    R.string.usage_access_missing
                                },
                            ),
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
                                Text(stringResource(R.string.grant_usage_access))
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
                label = { Text(stringResource(R.string.search_apps)) },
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
                    text = stringResource(
                        if (uiState.launchableApps.isEmpty()) {
                            R.string.loading_installed_apps
                        } else {
                            R.string.no_matching_apps
                        },
                    ),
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
                        title = stringResource(R.string.global_default),
                        subtitle = stringResource(R.string.global_default_desc),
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
                    Text(stringResource(R.string.close))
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
    val icon by produceState<ImageBitmap?>(
        initialValue = appIconCache.get(app.packageName),
        key1 = app.packageName,
    ) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                runCatching {
                    context.packageManager
                        .getApplicationIcon(app.packageName)
                        .toBitmap(ICON_SIZE_PX, ICON_SIZE_PX)
                        .asImageBitmap()
                }.getOrNull()?.also { appIconCache.put(app.packageName, it) }
            }
        }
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
                    bitmap = icon!!,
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
                text = assignedProfileName ?: stringResource(R.string.global),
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
