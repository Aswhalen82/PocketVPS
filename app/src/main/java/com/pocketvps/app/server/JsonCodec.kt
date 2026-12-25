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
        return JSONObject().apply {
            put("serviceRunning", state.serviceRunning)
            put("webServerRunning", state.webServerRunning)
            put("webPort", state.webPort)
            put("sshPort", state.sshPort)
            put("busy", state.busy)
            put("busyMessage", state.busyMessage)
            put("downloadProgress", state.downloadProgress.toDouble())
            put("root", JSONObject().apply {
                put("checked", state.root.checked)
                put("available", state.root.available)
                put("manager", state.root.manager)
                put("busyboxPath", state.root.busyboxPath)
                put("details", state.root.details)
            })
            put("rootfs", JSONObject().apply {
                put("installed", r.installed)
                put("mounted", r.mounted)
                put("distro", r.distro)
                put("arch", r.arch)
                put("path", r.path)
                put("sizeMb", r.sizeMb)
                put("sshInstalled", r.sshInstalled)
                put("sshRunning", r.sshRunning)
                put("sshPid", r.sshPid ?: JSONObject.NULL)
                put("nginxRunning", r.nginxRunning)
                put("cloudflaredInstalled", r.cloudflaredInstalled)
            })
            put("metrics", JSONObject().apply {
                put("cpuPercent", m.cpuPercent.toDouble())
                put("cpuCores", m.cpuCores)
                put("ramUsedMb", m.ramUsedMb)
                put("ramTotalMb", m.ramTotalMb)
                put("storageUsedGb", m.storageUsedGb.toDouble())
                put("storageTotalGb", m.storageTotalGb.toDouble())
                put("batteryPercent", m.batteryPercent)
                put("batteryTempC", m.batteryTempC.toDouble())
                put("isCharging", m.isCharging)
                put("deviceModel", m.deviceModel)
                put("androidVersion", m.androidVersion)
                put("kernelVersion", m.kernelVersion)
                put("uptimeSeconds", m.uptimeSeconds)
                put("primaryIp", m.primaryIp)
                put("localIps", JSONArray(m.localIps))
                put("networkType", m.networkType)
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
            put("stacks", JSONArray().apply {
                ChrootManager.PACKAGE_STACKS.forEach { s ->
                    put(JSONObject().apply {
                        put("id", s.id)
                        put("title", s.title)
                        put("description", s.description)
                        put("packages", JSONArray(s.apkPackages))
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
