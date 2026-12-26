package com.cpu.manager.ui.screens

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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cpu.manager.R
import com.cpu.manager.domain.model.CpuProfile
import com.cpu.manager.ui.DashboardUiState
import com.cpu.manager.ui.components.ClusterCard
import com.cpu.manager.ui.components.OverallUsageCard
import com.cpu.manager.ui.components.ProfileChipRow

@Composable
fun DashboardScreen(
    uiState: DashboardUiState,
    onSelectProfile: (CpuProfile) -> Unit,
    onRecheckRoot: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (uiState.isLoadingInitial) {
        Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    val state = uiState.systemState

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "overall") {
            OverallUsageCard(
                state = state,
                onRecheckRoot = onRecheckRoot,
            )
        }

        if (uiState.profiles.isNotEmpty()) {
            item(key = "profiles_header") {
                Text(
                    text = stringResource(R.string.quick_profiles),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            item(key = "profiles_row") {
                ProfileChipRow(
                    profiles = uiState.profiles,
                    activeProfileId = state.activeProfileId,
                    isApplying = uiState.isApplying,
                    onSelectProfile = onSelectProfile,
                )
            }
        }

        val activeProfile = uiState.profiles.firstOrNull { it.id == state.activeProfileId }
        if (uiState.driftedFields.isNotEmpty() && activeProfile != null) {
            item(key = "drift_banner") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.7f),
                    ),
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.modified_by_system, uiState.driftedFields.size),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        uiState.driftedFields.take(3).forEach { drift ->
                            Text(
                                text = stringResource(R.string.drift_item, drift),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                        if (uiState.driftedFields.size > 3) {
                            Text(
                                text = stringResource(R.string.drift_more, uiState.driftedFields.size - 3),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        FilledTonalButton(
                            onClick = { onSelectProfile(activeProfile) },
                            enabled = !uiState.isApplying,
                        ) {
                            Text(stringResource(R.string.reapply_profile, activeProfile.name))
                        }
                    }
                }
            }
        }

        item(key = "clusters_header") {
            Text(
                text = stringResource(R.string.cpu_clusters_header, state.clusters.size),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        items(state.clusters, key = { it.policyId }) { cluster ->
            val clusterCores = state.cores.filter { it.policyId == cluster.policyId }
            ClusterCard(
                cluster = cluster,
                cores = clusterCores,
            )
        }
    }
}
