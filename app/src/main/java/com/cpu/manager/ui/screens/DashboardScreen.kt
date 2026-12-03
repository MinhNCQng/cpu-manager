package com.cpu.manager.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.cpu.manager.domain.model.CpuProfile
import com.cpu.manager.ui.CpuUiState
import com.cpu.manager.ui.components.ClusterCard
import com.cpu.manager.ui.components.OverallUsageCard
import com.cpu.manager.ui.components.ProfileChipRow

@Composable
fun DashboardScreen(
    uiState: CpuUiState,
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
                    text = "Quick Profiles",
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

        item(key = "clusters_header") {
            Text(
                text = "CPU Clusters (${state.clusters.size})",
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
