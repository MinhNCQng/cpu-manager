package com.cpu.manager

import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.StringRes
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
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

private enum class NavTab(
    @param:StringRes val labelRes: Int,
    val icon: ImageVector,
) {
    DASHBOARD(R.string.tab_home, Icons.Default.Dashboard),
    CHARGING(R.string.tab_charging, Icons.Default.BatteryChargingFull),
    APPS(R.string.tab_apps, Icons.Default.Apps),
    PROFILES(R.string.tab_profiles, Icons.Default.Tune),
    SETTINGS(R.string.tab_settings, Icons.Default.Settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CpuManagerRoot() {
    val application = LocalContext.current.applicationContext as Application
    val factory = remember(application) { CpuViewModel.Factory(application) }
    val viewModel: CpuViewModel = viewModel(factory = factory)
    val snackbarHostState = remember { SnackbarHostState() }
    val snackbarMessage by viewModel.snackbarMessage.collectAsStateWithLifecycle()
    val editProfileUi by viewModel.editProfileUi.collectAsStateWithLifecycle()
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }

    LifecycleStartEffect(Unit) {
        viewModel.setMonitoringActive(true)
        onStopOrDispose {
            viewModel.setMonitoringActive(false)
        }
    }

    LaunchedEffect(snackbarMessage) {
        val msg = snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearSnackbar()
    }

    val currentTab = NavTab.entries[selectedTab]

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar {
                NavTab.entries.forEachIndexed { index, tab ->
                    val label = stringResource(tab.labelRes)
                    NavigationBarItem(
                        selected = selectedTab == index,
                        onClick = { selectedTab = index },
                        icon = { Icon(tab.icon, contentDescription = label) },
                        label = {
                            Text(
                                text = label,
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
            NavTab.DASHBOARD -> DashboardTab(viewModel, contentModifier)
            NavTab.CHARGING -> ChargingTab(viewModel, contentModifier)
            NavTab.APPS -> AppsTab(viewModel, contentModifier)
            NavTab.PROFILES -> ProfilesTab(viewModel, contentModifier)
            NavTab.SETTINGS -> SettingsTab(viewModel, contentModifier)
        }
    }

    editProfileUi?.let { edit ->
        EditProfileDialog(
            profile = edit.profile,
            hardwareClusters = edit.hardwareClusters,
            onDismiss = viewModel::dismissEdit,
            onSave = viewModel::saveProfile,
        )
    }
}

@Composable
private fun DashboardTab(
    viewModel: CpuViewModel,
    modifier: Modifier,
) {
    val state by viewModel.dashboardState.collectAsStateWithLifecycle()
    DashboardScreen(
        uiState = state,
        onSelectProfile = viewModel::applyProfile,
        onRecheckRoot = viewModel::recheckRoot,
        modifier = modifier,
    )
}

@Composable
private fun ChargingTab(
    viewModel: CpuViewModel,
    modifier: Modifier,
) {
    val charging by viewModel.charging.collectAsStateWithLifecycle()
    ChargingScreen(
        charging = charging,
        onToggleMonitoring = viewModel::setChargingMonitoring,
        modifier = modifier,
    )
}

@Composable
private fun AppsTab(
    viewModel: CpuViewModel,
    modifier: Modifier,
) {
    val state by viewModel.appsState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    AppsScreen(
        uiState = state,
        settings = settings,
        onTogglePerApp = viewModel::setPerAppProfilesEnabled,
        onRefreshUsageAccess = viewModel::refreshUsageAccess,
        onAssignProfile = viewModel::assignAppProfile,
        modifier = modifier,
    )
}

@Composable
private fun ProfilesTab(
    viewModel: CpuViewModel,
    modifier: Modifier,
) {
    val state by viewModel.profilesState.collectAsStateWithLifecycle()
    ProfilesScreen(
        uiState = state,
        onApplyProfile = viewModel::applyProfile,
        onCreateProfile = viewModel::startCreateProfile,
        onEditProfile = viewModel::startEditProfile,
        onDeleteProfile = viewModel::deleteProfile,
        modifier = modifier,
    )
}

@Composable
private fun SettingsTab(
    viewModel: CpuViewModel,
    modifier: Modifier,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val state by viewModel.settingsState.collectAsStateWithLifecycle()
    SettingsScreen(
        settings = settings,
        profiles = state.profiles,
        isRootGranted = state.isRootGranted,
        onPollingIntervalChange = viewModel::setPollingIntervalMs,
        onApplyOnBootChange = viewModel::setApplyOnBoot,
        onBootDelayChange = viewModel::setBootDelaySeconds,
        onScreenOffProfileChange = viewModel::setScreenOffProfileId,
        onRecheckRoot = viewModel::recheckRoot,
        modifier = modifier,
    )
}
