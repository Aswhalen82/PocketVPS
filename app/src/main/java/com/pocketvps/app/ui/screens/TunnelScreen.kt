package com.pocketvps.app.ui.screens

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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocketvps.app.model.VpsState
import com.pocketvps.app.service.VpsController
import com.pocketvps.app.ui.components.CopyableRow
import com.pocketvps.app.ui.components.StatusPill
import com.pocketvps.app.ui.components.VpsCard
import com.pocketvps.app.ui.theme.AccentAmber
import com.pocketvps.app.ui.theme.AccentCyan
import com.pocketvps.app.ui.theme.AccentEmerald
import com.pocketvps.app.ui.theme.AccentRose
import com.pocketvps.app.ui.theme.TextMuted
import com.pocketvps.app.ui.theme.TextPrimary

@Composable
fun TunnelScreen(
    state: VpsState,
    controller: VpsController,
) {
    val t = state.tunnel
    var targetUrl by remember { mutableStateOf(controller.prefs.tunnelTargetUrl) }
    var cfToken by remember { mutableStateOf(controller.prefs.cloudflareToken) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text("Akses Publik & Tunnel", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
        Text(
            "Jaringan seluler & banyak Wi-Fi ISP di Indonesia berada di balik CGNAT, sehingga port forwarding router sering tidak jalan. Gunakan tunnel di bawah ini.",
            color = TextMuted,
            fontSize = 12.sp,
        )

        VpsCard(borderColor = if (t.running) AccentEmerald.copy(alpha = 0.6f) else Color(0xFF25324A)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Cloudflare Tunnel", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = TextPrimary)
                StatusPill(
                    label = if (t.running) "AKTIF" else "NONAKTIF",
                    color = if (t.running) AccentEmerald else AccentAmber,
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(t.statusText, color = TextMuted, fontSize = 12.sp)
            if (t.publicUrl.isNotBlank()) {
                Spacer(Modifier.height(10.dp))
                CopyableRow("URL Publik (HTTPS)", t.publicUrl)
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(
                onClick = { controller.installCloudflaredAsync() },
                enabled = state.rootfs.installed && !state.busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    if (state.rootfs.cloudflaredInstalled) "Cek / Perbarui cloudflared" else "Pasang cloudflared di Chroot",
                    color = AccentCyan,
                )
            }
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = targetUrl,
                onValueChange = { targetUrl = it },
                label = { Text("Target Lokal Quick Tunnel") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { controller.tunnel.startQuickTunnel(targetUrl) },
                    enabled = state.rootfs.installed && !state.busy,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentCyan, contentColor = Color(0xFF04222A)),
                ) {
                    Text("Quick Tunnel", fontWeight = FontWeight.Bold)
                }
                Button(
                    onClick = { controller.tunnel.stopTunnel() },
                    enabled = t.running,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AccentRose, contentColor = Color.White),
                ) {
                    Text("Stop", fontWeight = FontWeight.Bold)
                }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = cfToken,
                onValueChange = { cfToken = it },
                label = { Text("Token Named Tunnel (Domain Pribadi)") },
                placeholder = { Text("eyJhIjoi...") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = { controller.tunnel.startNamedTunnel(cfToken) },
                enabled = state.rootfs.installed && cfToken.isNotBlank() && !state.busy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AccentEmerald, contentColor = Color(0xFF04241A)),
            ) {
                Text("Start Named Tunnel", fontWeight = FontWeight.Bold)
            }
        }

        VpsCard {
            Text("Tailscale (Mesh VPN Privat)", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
            Spacer(Modifier.height(4.dp))
            Text(
                "Status: ${if (t.tailscaleInstalled) "Terdeteksi ${t.tailscaleIp}" else "Belum terpasang"}",
                color = if (t.tailscaleInstalled) AccentEmerald else TextMuted,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Paling nyaman untuk SSH ke HP dari laptop di mana saja tanpa mengekspos port SSH ke internet publik. Pasang APK Tailscale di Android ATAU jalankan mode userspace di chroot:",
                color = TextMuted,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(8.dp))
            CopyableRow(
                "Perintah Tailscale Chroot",
                "apk add tailscale && tailscaled --tun=userspace-networking &",
            )
        }

        VpsCard {
            Text("Ngrok (Expose TCP / SSH Cepat)", fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = TextPrimary)
            Spacer(Modifier.height(4.dp))
            Text(
                "Status: ${if (t.ngrokInstalled) "Terpasang di chroot" else "Belum terpasang"}",
                color = if (t.ngrokInstalled) AccentEmerald else TextMuted,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Cocok untuk expose port SSH (${state.sshPort}) atau web server sementara saat testing.",
                color = TextMuted,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(8.dp))
            CopyableRow("Expose SSH", "ngrok tcp ${state.sshPort}")
            Spacer(Modifier.height(6.dp))
            CopyableRow("Expose Web Panel", "ngrok http ${state.webPort}")
            Spacer(Modifier.height(8.dp))
            Text(
                "Tips Jaringan: Jika memakai Tailscale/Ngrok/Cloudflare Tunnel, pastikan Web Admin Panel tetap memakai password kuat.",
                color = AccentAmber,
                fontSize = 11.sp,
                fontFamily = FontFamily.SansSerif,
            )
        }
    }
}
