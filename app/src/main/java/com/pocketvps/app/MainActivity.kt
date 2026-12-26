package com.pocketvps.app

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Folder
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.pocketvps.app.service.VpsController
import com.pocketvps.app.ui.screens.DashboardScreen
import com.pocketvps.app.ui.screens.DeployScreen
import com.pocketvps.app.ui.screens.FileManagerScreen
import com.pocketvps.app.ui.screens.LinuxScreen
import com.pocketvps.app.ui.screens.SettingsScreen
import com.pocketvps.app.ui.screens.TerminalScreen
import com.pocketvps.app.ui.screens.ToolboxScreen
import com.pocketvps.app.ui.screens.TunnelScreen
import com.pocketvps.app.ui.theme.AccentCyan
import com.pocketvps.app.ui.theme.BgObsidian
import com.pocketvps.app.ui.theme.BorderSlate
import com.pocketvps.app.ui.theme.PocketVpsTheme
import com.pocketvps.app.ui.theme.SurfaceCard
import com.pocketvps.app.ui.theme.SurfaceElevated
import com.pocketvps.app.ui.theme.TextMuted
import com.pocketvps.app.ui.theme.TextPrimary
import kotlinx.coroutines.delay

private enum class NavTab(val label: String, val icon: ImageVector) {
    DASHBOARD("Home", Icons.Rounded.Dashboard),
    LINUX("Linux", Icons.Rounded.Dns),
    FILES("Files", Icons.Rounded.Folder),
    TERMINAL("Shell", Icons.Rounded.Terminal),
    APPS("Apps", Icons.Rounded.RocketLaunch),
}

private enum class AppsSubTab(val label: String) {
    DEPLOY("Deploy"),
    TUNNEL("Tunnel"),
    TOOLBOX("Toolbox"),
}

class MainActivity : ComponentActivity() {

    private val latestIntent = mutableStateOf<android.content.Intent?>(null)

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestNotificationPermissionIfNeeded()

        val controller = VpsController.get(this)
        latestIntent.value = intent

        setContent {
            PocketVpsTheme {
                PocketVpsScaffold(controller, latestIntent.value) {
                    latestIntent.value = null
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        latestIntent.value = intent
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
private fun PocketVpsScaffold(
    controller: VpsController,
    incomingIntent: android.content.Intent?,
    onIntentHandled: () -> Unit,
) {
    val state by controller.state.collectAsState()
    var activeTab by remember { mutableStateOf(NavTab.DASHBOARD) }
    var appsSubTab by remember { mutableStateOf(AppsSubTab.DEPLOY) }
    var showSettings by remember { mutableStateOf(false) }

    LaunchedEffect(incomingIntent) {
        val i = incomingIntent ?: return@LaunchedEffect
        if (i.action == "com.pocketvps.app.SHORTCUT_TOGGLE_SERVER") {
            if (controller.state.value.serviceRunning) {
                controller.stopServerService()
            } else {
                controller.startServerService()
            }
            showSettings = false
            activeTab = NavTab.DASHBOARD
            onIntentHandled()
        } else {
            val tabExtra = i.getStringExtra("open_tab")
            if (!tabExtra.isNullOrBlank()) {
                showSettings = false
                activeTab = when (tabExtra) {
                    "terminal" -> NavTab.TERMINAL
                    "files" -> NavTab.FILES
                    "linux" -> NavTab.LINUX
                    "apps" -> NavTab.APPS
                    else -> NavTab.DASHBOARD
                }
                onIntentHandled()
            }
        }
    }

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
                            label = { Text(tab.label, maxLines = 1) },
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
                    NavTab.FILES -> FileManagerScreen(state, controller)
                    NavTab.TERMINAL -> TerminalScreen(controller)
                    NavTab.APPS -> Column(modifier = Modifier.fillMaxSize()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(SurfaceElevated)
                                .border(1.dp, BorderSlate, RoundedCornerShape(12.dp))
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            AppsSubTab.entries.forEach { sub ->
                                val selected = appsSubTab == sub
                                Text(
                                    text = sub.label,
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    color = if (selected) Color(0xFF04222A) else TextMuted,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(if (selected) AccentCyan else Color.Transparent)
                                        .clickable { appsSubTab = sub }
                                        .padding(vertical = 8.dp),
                                )
                            }
                        }
                        Box(modifier = Modifier.weight(1f)) {
                            when (appsSubTab) {
                                AppsSubTab.DEPLOY -> DeployScreen(state, controller)
                                AppsSubTab.TUNNEL -> TunnelScreen(state, controller)
                                AppsSubTab.TOOLBOX -> ToolboxScreen(state, controller)
                            }
                        }
                    }
                }
            }
        }
    }
}
