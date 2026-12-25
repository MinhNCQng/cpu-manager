package com.cpu.manager.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cpu.manager.BuildConfig
import com.cpu.manager.domain.model.AppSettings
import com.cpu.manager.domain.model.CpuProfile
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(
    settings: AppSettings,
    profiles: List<CpuProfile>,
    isRootGranted: Boolean,
    onPollingIntervalChange: (Long) -> Unit,
    onApplyOnBootChange: (Boolean) -> Unit,
    onBootDelayChange: (Int) -> Unit,
    onScreenOffProfileChange: (String?) -> Unit,
    onRecheckRoot: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var pollingSlider by remember(settings.pollingIntervalMs) {
        mutableFloatStateOf(settings.pollingIntervalMs.toFloat().coerceIn(500f, 5000f))
    }
    var bootDelaySlider by remember(settings.bootDelaySeconds) {
        mutableFloatStateOf(settings.bootDelaySeconds.toFloat().coerceIn(10f, 60f))
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            ),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "Monitoring",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Refresh interval: ${(pollingSlider / 250f).roundToInt() * 250} ms",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Slider(
                    value = pollingSlider,
                    onValueChange = { pollingSlider = it },
                    onValueChangeFinished = {
                        onPollingIntervalChange((pollingSlider / 250f).roundToInt() * 250L)
                    },
                    valueRange = 500f..5000f,
                    steps = 17,
                )
                Text(
                    text = "Polling pauses automatically when the app is in the background.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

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
                            text = "Apply Active Profile on Boot",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "Includes boot-loop safety guard (auto-disables if interrupted).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(
                        checked = settings.applyOnBoot,
                        onCheckedChange = onApplyOnBootChange,
                    )
                }

                if (settings.bootCrashDetected) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Safety guard triggered: previous boot apply did not finish cleanly, so Apply on Boot was automatically disabled.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                if (settings.applyOnBoot) {
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = "Boot delay: ${bootDelaySlider.roundToInt()} seconds",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Slider(
                        value = bootDelaySlider,
                        onValueChange = { bootDelaySlider = it },
                        onValueChangeFinished = {
                            onBootDelayChange(bootDelaySlider.roundToInt())
                        },
                        valueRange = 10f..60f,
                        steps = 9,
                    )
                    Text(
                        text = "30–45s is recommended on ColorOS / HyperOS / OneUI so vendor PowerHAL finishes booting first.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            ),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "Screen-off profile",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = "Applied while the screen is off. Waking re-applies the foreground app's profile.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                ScreenOffProfileDropdown(
                    selectedProfileId = settings.screenOffProfileId,
                    profiles = profiles,
                    onSelected = onScreenOffProfileChange,
                )
            }
        }

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
            ),
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "Root & About",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "Root status: ${if (isRootGranted) "Granted (Persistent libsu shell)" else "Not granted"}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    text = "Version: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(10.dp))
                Button(onClick = onRecheckRoot) {
                    Text("Recheck Root Access")
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScreenOffProfileDropdown(
    selectedProfileId: String?,
    profiles: List<CpuProfile>,
    onSelected: (String?) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedName = profiles.firstOrNull { it.id == selectedProfileId }?.name
        ?: "Global active profile"
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
    ) {
        OutlinedTextField(
            value = selectedName,
            onValueChange = {},
            readOnly = true,
            label = { Text("Screen-off profile") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuItem(
                text = { Text("Global active profile") },
                onClick = {
                    onSelected(null)
                    expanded = false
                },
            )
            profiles.forEach { profile ->
                DropdownMenuItem(
                    text = { Text(profile.name) },
                    onClick = {
                        onSelected(profile.id)
                        expanded = false
                    },
                )
            }
        }
    }
}
