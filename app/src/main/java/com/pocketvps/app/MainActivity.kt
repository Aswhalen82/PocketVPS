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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.RocketLaunch
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.pocketvps.app.service.VpsController
import com.pocketvps.app.ui.screens.DashboardScreen
import com.pocketvps.app.ui.screens.DeployScreen
import com.pocketvps.app.ui.screens.LinuxScreen
import com.pocketvps.app.ui.screens.SettingsScreen
import com.pocketvps.app.ui.screens.TerminalScreen
import com.pocketvps.app.ui.screens.TunnelScreen
import com.pocketvps.app.ui.theme.AccentCyan
import com.pocketvps.app.ui.theme.BgObsidian
import com.pocketvps.app.ui.theme.PocketVpsTheme
import com.pocketvps.app.ui.theme.SurfaceCard
import com.pocketvps.app.ui.theme.TextMuted
import com.pocketvps.app.ui.theme.TextPrimary
import kotlinx.coroutines.delay

private enum class NavTab(val label: String, val icon: ImageVector) {
    DASHBOARD("Home", Icons.Rounded.Dashboard),
    LINUX("Linux", Icons.Rounded.Dns),
    APPS("Apps", Icons.Rounded.RocketLaunch),
    TERMINAL("Shell", Icons.Rounded.Terminal),
    TUNNEL("Tunnel", Icons.Rounded.Cloud),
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
    var showSettings by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            controller.sampleMetricsOnly()
            delay(2_000L)
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = BgObsidian,
        bottomBar = {
            if (!showSettings) {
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
            }
        },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (showSettings) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { showSettings = false }) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                                contentDescription = "Kembali",
                                tint = AccentCyan,
                            )
                        }
                        Text("Kembali ke Dashboard", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                    }
                    SettingsScreen(state, controller)
                }
            } else {
                when (activeTab) {
                    NavTab.DASHBOARD -> DashboardScreen(state, controller, onOpenSettings = { showSettings = true })
                    NavTab.LINUX -> LinuxScreen(state, controller)
                    NavTab.APPS -> DeployScreen(state, controller)
                    NavTab.TERMINAL -> TerminalScreen(controller)
                    NavTab.TUNNEL -> TunnelScreen(state, controller)
                }
            }
        }
    }
}
