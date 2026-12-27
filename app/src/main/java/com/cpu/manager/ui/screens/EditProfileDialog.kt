package com.cpu.manager.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cpu.manager.R
import com.cpu.manager.domain.model.ClusterSetting
import com.cpu.manager.domain.model.CpuCluster
import com.cpu.manager.domain.model.CpuProfile
import com.cpu.manager.domain.model.formatFrequencyKHz

@Composable
fun EditProfileDialog(
    profile: CpuProfile,
    hardwareClusters: List<CpuCluster>,
    onDismiss: () -> Unit,
    onSave: (CpuProfile) -> Unit,
    onResetDefault: (() -> Unit)? = null,
) {
    var name by remember(profile.id) { mutableStateOf(profile.name) }
    var description by remember(profile.id) { mutableStateOf(profile.description) }

    val policyIdsKey = remember(hardwareClusters) { hardwareClusters.map { it.policyId } }
    val clusterSettings = remember(profile.id, policyIdsKey) {
        val existingByPolicy = profile.clusters.associateBy { it.policyId }
        val initial = if (hardwareClusters.isNotEmpty()) {
            hardwareClusters.map { hw ->
                existingByPolicy[hw.policyId] ?: ClusterSetting(
                    policyId = hw.policyId,
                    governor = hw.currentGovernor,
                    minFreqKHz = hw.currentMinFreqKHz,
                    maxFreqKHz = hw.currentMaxFreqKHz,
                )
            }
        } else {
            profile.clusters
        }
        mutableStateListOf<ClusterSetting>().apply { addAll(initial) }
    }

    val hwByPolicy = remember(hardwareClusters) { hardwareClusters.associateBy { it.policyId } }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (profile.isDefault) R.string.edit_default_profile else R.string.configure_profile,
                ),
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.profile_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text(stringResource(R.string.description)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )

                HorizontalDivider()

                clusterSettings.forEachIndexed { index, setting ->
                    val hw = hwByPolicy[setting.policyId]
                    val title = hw?.name ?: stringResource(R.string.policy_fallback, setting.policyId)
                    val governors = hw?.availableGovernors.orEmpty().ifEmpty { listOf(setting.governor) }
                    val freqs = hw?.availableFrequenciesKHz.orEmpty()
                        .ifEmpty { listOf(setting.minFreqKHz, setting.maxFreqKHz).distinct().sorted() }

                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )

                    GovernorDropdown(
                        selected = setting.governor,
                        options = governors,
                        onSelected = { gov ->
                            clusterSettings[index] = setting.copy(governor = gov)
                        },
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FrequencyDropdown(
                            label = stringResource(R.string.min_freq),
                            selectedKHz = setting.minFreqKHz,
                            optionsKHz = freqs,
                            onSelected = { minF ->
                                val adjustedMax = maxOf(setting.maxFreqKHz, minF)
                                clusterSettings[index] = setting.copy(
                                    minFreqKHz = minF,
                                    maxFreqKHz = adjustedMax,
                                )
                            },
                            modifier = Modifier.weight(1f),
                        )
                        FrequencyDropdown(
                            label = stringResource(R.string.max_freq),
                            selectedKHz = setting.maxFreqKHz,
                            optionsKHz = freqs,
                            onSelected = { maxF ->
                                val adjustedMin = minOf(setting.minFreqKHz, maxF)
                                clusterSettings[index] = setting.copy(
                                    minFreqKHz = adjustedMin,
                                    maxFreqKHz = maxF,
                                )
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    val hwMax = hw?.hardwareMaxFreqKHz ?: setting.maxFreqKHz
                    if (hwMax > 0L && (setting.minFreqKHz >= setting.maxFreqKHz || setting.minFreqKHz >= (hwMax * 80L) / 100L)) {
                        Text(
                            text = stringResource(R.string.high_min_freq_warning),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                }

                if (profile.isDefault && onResetDefault != null) {
                    HorizontalDivider()
                    OutlinedButton(
                        onClick = onResetDefault,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.reset_to_stock))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        profile.copy(
                            name = name,
                            description = description,
                            clusters = clusterSettings.toList(),
                        ),
                    )
                },
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GovernorDropdown(
    selected: String,
    options: List<String>,
    onSelected: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
    ) {
        OutlinedTextField(
            value = selected,
            onValueChange = {},
            readOnly = true,
            label = { Text(stringResource(R.string.governor)) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            options.forEach { gov ->
                DropdownMenuItem(
                    text = { Text(gov) },
                    onClick = {
                        onSelected(gov)
                        expanded = false
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FrequencyDropdown(
    label: String,
    selectedKHz: Long,
    optionsKHz: List<Long>,
    onSelected: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded },
        modifier = modifier,
    ) {
        OutlinedTextField(
            value = formatFrequencyKHz(selectedKHz),
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .fillMaxWidth(),
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            optionsKHz.forEach { freq ->
                DropdownMenuItem(
                    text = { Text(formatFrequencyKHz(freq)) },
                    onClick = {
                        onSelected(freq)
                        expanded = false
                    },
                )
            }
        }
    }
}
