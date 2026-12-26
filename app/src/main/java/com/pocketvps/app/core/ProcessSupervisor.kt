package com.pocketvps.app.core

import com.pocketvps.app.data.LogStore
import com.pocketvps.app.model.DeployedApp
import kotlinx.coroutines.delay
import java.util.concurrent.ConcurrentHashMap

/**
 * Keeps deployed apps/bots alive with ordered startup and exponential backoff restarts
 * (5s -> 10s -> 20s -> 40s -> 60s max).
 */
class ProcessSupervisor(
    private val deployer: AppDeployManager,
    private val logs: LogStore,
) {
    data class RestartTracker(
        val attempts: Int = 0,
        val totalRestarts: Int = 0,
        val nextEligibleMs: Long = 0L,
        val lastRestartAtMs: Long = 0L,
    )

    private val trackers = ConcurrentHashMap<String, RestartTracker>()
    private val manualStops = ConcurrentHashMap.newKeySet<String>()

    fun markManualStop(slug: String) {
        manualStops.add(slug)
        trackers.remove(slug)
    }

    fun markStarted(slug: String) {
        manualStops.remove(slug)
        trackers.compute(slug) { _, old ->
            RestartTracker(
                attempts = 0,
                totalRestarts = old?.totalRestarts ?: 0,
                nextEligibleMs = 0L,
                lastRestartAtMs = old?.lastRestartAtMs ?: 0L,
            )
        }
    }

    fun decorateApps(apps: List<DeployedApp>): List<DeployedApp> {
        return orderAppsForStart(apps).map { app ->
            val t = trackers[app.slug]
            app.copy(
                manuallyStopped = app.manuallyStopped || manualStops.contains(app.slug),
                restartCount = t?.totalRestarts ?: 0,
                lastRestartAtMs = t?.lastRestartAtMs ?: 0L,
            )
        }
    }

    suspend fun startOrderedOnBoot() {
        val apps = runCatching { deployer.listApps() }.getOrDefault(emptyList())
        val targets = orderAppsForStart(apps).filter { it.autoRestart && !it.manuallyStopped && !manualStops.contains(it.slug) && !it.running }
        for (app in targets) {
            logs.info(TAG, "Auto-start (urutan ${app.startOrder}): ${app.name}")
            val res = deployer.startApp(app)
            if (res.isSuccess) {
                logs.ok(TAG, "Auto-start berhasil: ${app.name}")
                markStarted(app.slug)
            } else {
                recordFailure(app.slug, System.currentTimeMillis())
                logs.warn(TAG, "Auto-start gagal untuk ${app.name}: ${res.combined.take(120)}")
            }
            delay(800L)
        }
    }

    suspend fun tick(nowMs: Long = System.currentTimeMillis()) {
        val apps = runCatching { deployer.listApps() }.getOrDefault(emptyList())
        if (apps.isEmpty()) return

        // Reset backoff counter for apps confirmed running
        apps.filter { it.running }.forEach { app ->
            val t = trackers[app.slug]
            if (t != null && t.attempts > 0) {
                trackers[app.slug] = t.copy(attempts = 0, nextEligibleMs = 0L)
            }
        }

        val toRestart = selectAppsToRestart(
            apps = apps,
            manualStops = manualStops,
            trackers = trackers,
            nowMs = nowMs,
        )
        for (app in toRestart) {
            val prev = trackers[app.slug] ?: RestartTracker()
            val nextAttempt = prev.attempts + 1
            val backoffMs = computeBackoffMs(nextAttempt)
            trackers[app.slug] = prev.copy(
                attempts = nextAttempt,
                totalRestarts = prev.totalRestarts + 1,
                nextEligibleMs = nowMs + backoffMs,
                lastRestartAtMs = nowMs,
            )
            logs.warn(TAG, "Auto-restart #${prev.totalRestarts + 1} (${backoffMs / 1000}s backoff): ${app.name}")
            val res = deployer.startApp(app)
            if (res.isSuccess) {
                logs.ok(TAG, "Supervisor menghidupkan kembali ${app.name}")
            } else {
                logs.error(TAG, "Supervisor gagal restart ${app.name}: ${res.combined.take(120)}")
            }
        }
    }

    private fun recordFailure(slug: String, nowMs: Long) {
        val prev = trackers[slug] ?: RestartTracker()
        val nextAttempt = prev.attempts + 1
        trackers[slug] = prev.copy(
            attempts = nextAttempt,
            nextEligibleMs = nowMs + computeBackoffMs(nextAttempt),
        )
    }

    companion object {
        const val TAG = "Supervisor"
        const val BASE_BACKOFF_MS = 5_000L
        const val MAX_BACKOFF_MS = 60_000L

        fun computeBackoffMs(attempts: Int): Long {
            val shift = (attempts - 1).coerceIn(0, 4)
            return (BASE_BACKOFF_MS * (1L shl shift)).coerceAtMost(MAX_BACKOFF_MS)
        }

        fun orderAppsForStart(apps: List<DeployedApp>): List<DeployedApp> {
            return apps.sortedWith(
                compareBy<DeployedApp>({ it.startOrder }, { it.createdAt }, { it.slug }),
            )
        }

        fun selectAppsToRestart(
            apps: List<DeployedApp>,
            manualStops: Set<String>,
            trackers: Map<String, RestartTracker>,
            nowMs: Long,
        ): List<DeployedApp> {
            return orderAppsForStart(apps).filter { app ->
                if (!app.autoRestart || app.running) return@filter false
                if (app.manuallyStopped || manualStops.contains(app.slug)) return@filter false
                val t = trackers[app.slug]
                t == null || nowMs >= t.nextEligibleMs
            }
        }
    }
}
