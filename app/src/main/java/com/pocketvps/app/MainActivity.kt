package com.pocketvps.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.content.ContextCompat
import com.pocketvps.app.service.VpsController
import com.pocketvps.app.ui.screens.DashboardScreen
import com.pocketvps.app.ui.screens.LinuxScreen
import com.pocketvps.app.ui.screens.SettingsScreen
import com.pocketvps.app.ui.screens.TerminalScreen
import com.pocketvps.app.ui.screens.TunnelScreen
import com.pocketvps.app.ui.theme.AccentCyan
import com.pocketvps.app.ui.theme.BgObsidian
import com.pocketvps.app.ui.theme.PocketVpsTheme
import com.pocketvps.app.ui.theme.SurfaceCard
import com.pocketvps.app.ui.theme.TextMuted

private enum class NavTab(val label: String, val icon: ImageVector) {
    DASHBOARD("Home", Icons.Rounded.Dashboard),
    LINUX("Linux", Icons.Rounded.Dns),
    TERMINAL("Shell", Icons.Rounded.Terminal),
    TUNNEL("Tunnel", Icons.Rounded.Cloud),
    SETTINGS("Setelan", Icons.Rounded.Settings),
}

class MainActivity : ComponentActivity() {

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationPermissionIfNeeded()

        val controller = VpsController.get(this)

        setContent {
            PocketVpsTheme {
                PocketVpsScaffold(controller)
            }
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
}

@Composable
private fun PocketVpsScaffold(controller: VpsController) {
    val state by controller.state.collectAsState()
    var activeTab by remember { mutableStateOf(NavTab.DASHBOARD) }

    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (true) {
            controller.sampleMetricsOnly()
            kotlinx.coroutines.delay(2_000L)
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = BgObsidian,
        bottomBar = {
            NavigationBar(containerColor = SurfaceCard) {
                NavTab.entries.forEach { tab ->
                    NavigationBarItem(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = AccentCyan,
                            selectedTextColor = AccentCyan,
                            unselectedIconColor = TextMuted,
                            unselectedTextColor = TextMuted,
                            indicatorColor = AccentCyan.copy(alpha = 0.14f),
                        ),
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            when (activeTab) {
                NavTab.DASHBOARD -> DashboardScreen(state, controller)
                NavTab.LINUX -> LinuxScreen(state, controller)
                NavTab.TERMINAL -> TerminalScreen(controller)
                NavTab.TUNNEL -> TunnelScreen(state, controller)
                NavTab.SETTINGS -> SettingsScreen(state, controller)
            }
        }
    }
}
