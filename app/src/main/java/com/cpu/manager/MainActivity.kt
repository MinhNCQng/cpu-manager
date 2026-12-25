package com.cpu.manager

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.cpu.manager.ui.CpuViewModel
import com.cpu.manager.ui.screens.AppsScreen
import com.cpu.manager.ui.screens.ChargingScreen
import com.cpu.manager.ui.screens.DashboardScreen
import com.cpu.manager.ui.screens.EditProfileDialog
import com.cpu.manager.ui.screens.ProfilesScreen
import com.cpu.manager.ui.screens.SettingsScreen
import com.cpu.manager.ui.theme.CpuManagerTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            CpuManagerTheme {
                CpuManagerRoot()
            }
        }
    }
}

private enum class NavTab(val label: String, val icon: ImageVector) {
    DASHBOARD("Home", Icons.Default.Dashboard),
    CHARGING("Charging", Icons.Default.BatteryChargingFull),
    APPS("Apps", Icons.Default.Apps),
    PROFILES("Profiles", Icons.Default.Tune),
    SETTINGS("Settings", Icons.Default.Settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CpuManagerRoot(
    viewModel: CpuViewModel = viewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    // Lifecycle-aware polling: runs only while Activity is STARTED (foreground)
    LifecycleStartEffect(Unit) {
        viewModel.setMonitoringActive(true)
        onStopOrDispose {
            viewModel.setMonitoringActive(false)
        }
    }

    LaunchedEffect(uiState.snackbarMessage) {
        val msg = uiState.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearSnackbar()
    }

    val currentTab = NavTab.entries[selectedTab]

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("CPU Manager") },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar {
                NavTab.entries.forEachIndexed { index, tab ->
                    NavigationBarItem(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = {
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                softWrap = false,
                            )
                        },
                    )
                }
            }
        },
    ) { innerPadding ->
        val contentModifier = Modifier.padding(innerPadding)
        when (currentTab) {
            NavTab.DASHBOARD -> DashboardScreen(
                uiState = uiState,
                onSelectProfile = viewModel::applyProfile,
                onRecheckRoot = viewModel::recheckRoot,
                modifier = contentModifier,
            )
            NavTab.CHARGING -> ChargingScreen(
                charging = uiState.charging,
                onToggleMonitoring = viewModel::setChargingMonitoring,
                modifier = contentModifier,
            )
            NavTab.APPS -> AppsScreen(
                uiState = uiState,
                settings = settings,
                onTogglePerApp = viewModel::setPerAppProfilesEnabled,
                onRefreshUsageAccess = viewModel::refreshUsageAccess,
                onAssignProfile = viewModel::assignAppProfile,
                modifier = contentModifier,
            )
            NavTab.PROFILES -> ProfilesScreen(
                uiState = uiState,
                onApplyProfile = viewModel::applyProfile,
                onCreateProfile = viewModel::startCreateProfile,
                onEditProfile = viewModel::startEditProfile,
                onDeleteProfile = viewModel::deleteProfile,
                modifier = contentModifier,
            )
            NavTab.SETTINGS -> SettingsScreen(
                settings = settings,
                profiles = uiState.profiles,
                isRootGranted = uiState.systemState.isRootGranted,
                onPollingIntervalChange = viewModel::setPollingIntervalMs,
                onApplyOnBootChange = viewModel::setApplyOnBoot,
                onBootDelayChange = viewModel::setBootDelaySeconds,
                onScreenOffProfileChange = viewModel::setScreenOffProfileId,
                onRecheckRoot = viewModel::recheckRoot,
                modifier = contentModifier,
            )
        }
    }

    uiState.editingProfile?.let { profile ->
        EditProfileDialog(
            profile = profile,
            hardwareClusters = uiState.systemState.clusters,
            onDismiss = viewModel::dismissEdit,
            onSave = viewModel::saveProfile,
        )
    }
}
