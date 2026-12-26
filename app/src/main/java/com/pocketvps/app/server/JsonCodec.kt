package com.pocketvps.app.server

import com.pocketvps.app.core.ChrootManager
import com.pocketvps.app.model.LogEntry
import com.pocketvps.app.model.VpsState
import org.json.JSONArray
import org.json.JSONObject

object JsonCodec {

    fun stateToJson(state: VpsState): JSONObject {
        val m = state.metrics
        val r = state.rootfs
        val t = state.tunnel
        val ic = state.installConsole
        return JSONObject().apply {
            put("serviceRunning", state.serviceRunning)
            put("webServerRunning", state.webServerRunning)
            put("webPort", state.webPort)
            put("sshPort", state.sshPort)
            put("runtimeMode", state.runtimeMode.id)
            put("activeRuntime", state.activeRuntime)
            put("prootAvailable", state.prootAvailable)
            put("busy", state.busy)
            put("busyMessage", state.busyMessage)
            put("downloadProgress", state.downloadProgress.toDouble())
            put("root", JSONObject().apply {
                put("checked", state.root.checked)
                put("available", state.root.available)
                put("mountMasterSupported", state.root.mountMasterSupported)
                put("manager", state.root.manager)
                put("busyboxPath", state.root.busyboxPath)
                put("details", state.root.details)
            })
            put("rootfs", JSONObject().apply {
                put("installed", r.installed)
                put("mounted", r.mounted)
                put("distro", r.distro)
                put("pkgManager", r.pkgManager)
                put("arch", r.arch)
                put("path", r.path)
                put("sizeMb", r.sizeMb)
                put("sshInstalled", r.sshInstalled)
                put("sshRunning", r.sshRunning)
                put("sshPid", r.sshPid ?: JSONObject.NULL)
                put("nginxRunning", r.nginxRunning)
                put("cloudflaredInstalled", r.cloudflaredInstalled)
                put("pm2Installed", r.pm2Installed)
                put("installedStacks", JSONObject().apply {
                    r.installedStacks.forEach { (k, v) -> put(k, v) }
                })
            })
            put("metrics", JSONObject().apply {
                put("cpuPercent", m.cpuPercent.toDouble())
                put("cpuCores", m.cpuCores)
                put("cpuFreqMhz", m.cpuFreqMhz)
                put("loadAvg1m", m.loadAvg1m.toDouble())
                put("loadAvg5m", m.loadAvg5m.toDouble())
                put("ramUsedMb", m.ramUsedMb)
                put("ramAvailMb", m.ramAvailMb)
                put("ramTotalMb", m.ramTotalMb)
                put("swapUsedMb", m.swapUsedMb)
                put("swapTotalMb", m.swapTotalMb)
                put("storageUsedGb", m.storageUsedGb.toDouble())
                put("storageFreeGb", m.storageFreeGb.toDouble())
                put("storageTotalGb", m.storageTotalGb.toDouble())
                put("batteryPercent", m.batteryPercent)
                put("batteryTempC", m.batteryTempC.toDouble())
                put("batteryVoltageMv", m.batteryVoltageMv)
                put("batteryCurrentMa", m.batteryCurrentMa)
                put("batteryPowerW", m.batteryPowerW.toDouble())
                put("batteryHealth", m.batteryHealth)
                put("isCharging", m.isCharging)
                put("deviceModel", m.deviceModel)
                put("androidVersion", m.androidVersion)
                put("kernelVersion", m.kernelVersion)
                put("uptimeSeconds", m.uptimeSeconds)
                put("primaryIp", m.primaryIp)
                put("localIps", JSONArray(m.localIps))
                put("networkType", m.networkType)
                put("rxSpeedKbps", m.rxSpeedKbps.toDouble())
                put("txSpeedKbps", m.txSpeedKbps.toDouble())
                put("rxTotalMb", m.rxTotalMb.toDouble())
                put("txTotalMb", m.txTotalMb.toDouble())
                put("thermalWarning", m.thermalWarning)
                put("cpuHistory", JSONArray(m.cpuHistory.map { it.toDouble() }))
                put("ramHistory", JSONArray(m.ramHistory.map { it.toDouble() }))
            })
            put("tunnel", JSONObject().apply {
                put("running", t.running)
                put("mode", t.mode.id)
                put("publicUrl", t.publicUrl)
                put("targetUrl", t.targetUrl)
                put("statusText", t.statusText)
                put("tailscaleInstalled", t.tailscaleInstalled)
                put("tailscaleIp", t.tailscaleIp)
                put("ngrokInstalled", t.ngrokInstalled)
            })
            put("installConsole", JSONObject().apply {
                put("title", ic.title)
                put("running", ic.running)
                put("exitCode", ic.exitCode ?: JSONObject.NULL)
                put("lines", JSONArray().apply {
                    ic.lines.takeLast(200).forEach { l ->
                        put(JSONObject().apply {
                            put("text", l.text)
                            put("kind", l.kind.name.lowercase())
                        })
                    }
                })
            })
            put("deployedApps", JSONArray().apply {
                state.deployedApps.forEach { a ->
                    put(JSONObject().apply {
                        put("slug", a.slug)
                        put("name", a.name)
                        put("type", a.type.id)
                        put("typeLabel", a.type.label)
                        put("sourceKind", a.sourceKind)
                        put("repoUrl", a.repoUrl)
                        put("branch", a.branch)
                        put("port", a.port)
                        put("path", a.path)
                        put("running", a.running)
                        put("pid", a.pid ?: JSONObject.NULL)
                    })
                }
            })
            put("stacks", JSONArray().apply {
                ChrootManager.PACKAGE_STACKS.forEach { s ->
                    val installedVer = r.installedStacks[s.id]
                    put(JSONObject().apply {
                        put("id", s.id)
                        put("title", s.title)
                        put("description", s.description)
                        put("packages", JSONArray(
                            when (r.pkgManager) {
                                "apt" -> s.aptPackages
                                "pacman" -> s.pacmanPackages
                                else -> s.apkPackages
                            },
                        ))
                        put("installed", installedVer != null)
                        put("version", installedVer ?: "")
                    })
                }
            })
        }
    }

    fun logsToJson(logs: List<LogEntry>): JSONArray {
        return JSONArray().apply {
            logs.takeLast(250).forEach { e ->
                put(JSONObject().apply {
                    put("timestamp", e.timestamp)
                    put("source", e.source)
                    put("level", e.level.tag)
                    put("message", e.message)
                })
            }
        }
    }

    fun fileListToJson(files: List<Map<String, Any>>): JSONArray {
        return JSONArray().apply {
            files.forEach { item ->
                put(JSONObject().apply {
                    item.forEach { (k, v) -> put(k, v) }
                })
            }
        }
    }
}
