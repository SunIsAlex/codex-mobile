package app.codexmobile.notify

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.IBinder
import android.os.PowerManager
import androidx.core.content.ContextCompat
import app.codexmobile.data.ConnectionStatus
import app.codexmobile.repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class CodexService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wakeLock: PowerManager.WakeLock? = null
    private val notifiedRequests = mutableSetOf<String>()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Notifier.ensureChannels(this)
        startForeground(
            Notifier.SERVICE_NOTIF_ID,
            Notifier.buildServiceNotification(this, "Connecting to Codex…"),
        )
        val repo = repository
        if (repo.settings.isConfigured()) {
            repo.connectAsync()
        }
        scope.launch {
            repo.state.collect { st ->
                val statusLabel = when (st.connection) {
                    ConnectionStatus.Ready -> {
                        val runningCount = st.runningThreads.size
                        if (runningCount > 0) "$runningCount active task(s)" else "Connected (${repo.settings.host}:${repo.settings.port})"
                    }
                    ConnectionStatus.Connecting, ConnectionStatus.Initializing -> "Connecting…"
                    ConnectionStatus.Reconnecting -> "Reconnecting…"
                    ConnectionStatus.Disconnected -> "Disconnected"
                }
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                nm.notify(Notifier.SERVICE_NOTIF_ID, Notifier.buildServiceNotification(this@CodexService, statusLabel))

                // Ongoing progress notification for active thread
                val running = st.runningThreads.firstOrNull()
                if (running != null && repo.settings.notify) {
                    val detail = st.threadDetails[running.id]?.orderedItems?.lastOrNull()?.let { item ->
                        when (item.type) {
                            "commandExecution" -> "$ ${item.command.take(60)}"
                            "fileChange" -> "Editing ${item.fileChanges.firstOrNull()?.path ?: "files"}"
                            "agentMessage" -> item.text.take(80)
                            "reasoning" -> "Reasoning…"
                            else -> "Working…"
                        }
                    } ?: "Running…"
                    Notifier.showRunningProgress(this@CodexService, running.id, running.displayTitle, detail)
                    updateWakeLock(true)
                } else {
                    Notifier.clearRunningProgress(this@CodexService)
                    updateWakeLock(false)
                }

                // Approval notifications when backgrounded
                val currentIds = st.pendingInteractions.map { it.requestId }.toSet()
                val gone = notifiedRequests - currentIds
                for (id in gone) {
                    Notifier.dismissApproval(this@CodexService, id)
                    notifiedRequests.remove(id)
                }
                if (repo.settings.notify && !st.isAppForeground) {
                    for (interaction in st.pendingInteractions) {
                        if (notifiedRequests.add(interaction.requestId)) {
                            Notifier.showApprovalNotification(this@CodexService, interaction)
                        }
                    }
                }
            }
        }
    }

    private fun updateWakeLock(hasRunningTask: Boolean) {
        val pref = repository.settings.keepAwake
        val shouldHold = hasRunningTask && when (pref) {
            "always" -> true
            "charging" -> isCharging()
            else -> false
        }
        if (shouldHold) {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "codexmobile:task").apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld == false) {
                runCatching { wakeLock?.acquire(60 * 60 * 1000L) }
            }
        } else {
            if (wakeLock?.isHeld == true) {
                runCatching { wakeLock?.release() }
            }
        }
    }

    private fun isCharging(): Boolean {
        val status = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        return status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        if (wakeLock?.isHeld == true) runCatching { wakeLock?.release() }
        Notifier.clearRunningProgress(this)
        super.onDestroy()
    }

    companion object {
        fun start(context: Context) {
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, CodexService::class.java))
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, CodexService::class.java))
            }
        }
    }
}
