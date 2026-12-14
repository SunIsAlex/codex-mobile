package app.codexmobile.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import app.codexmobile.repository

/**
 * Starts or revives `codex app-server` inside Termux via `com.termux.RUN_COMMAND`.
 * Android apps cannot directly execute Termux binaries; Termux runs `server/codex-server.sh`.
 */
object ServerLauncher {
    const val PERMISSION = "com.termux.permission.RUN_COMMAND"
    private const val TERMUX = "com.termux"
    private const val HOME = "/data/data/com.termux/files/home"
    const val SERVER_SCRIPT = "$HOME/codex-mobile/server/codex-server.sh"
    const val EXTRA_PAIR = "pair"

    fun manualCommand(port: Int = CodexSettings.DEFAULT_PORT): String =
        "bash ~/codex-mobile/server/codex-server.sh start --port $port --pair"

    fun termuxInstalled(context: Context): Boolean =
        runCatching { context.packageManager.getPackageInfo(TERMUX, 0) }.isSuccess

    fun permitted(context: Context): Boolean =
        context.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    fun start(context: Context, port: Int, pair: Boolean = true, replace: Boolean = false) {
        val pairFlag = if (pair) " --pair" else ""
        val replaceFlag = if (replace) " --replace" else ""
        val script = "bash '$SERVER_SCRIPT' start --host 127.0.0.1 --port $port$pairFlag$replaceFlag"
        val result = PendingIntent.getBroadcast(
            context,
            if (pair) 201 else 202,
            Intent(context, ServerStartReceiver::class.java).putExtra(EXTRA_PAIR, pair),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val intent = Intent("com.termux.RUN_COMMAND")
            .setClassName(TERMUX, "com.termux.app.RunCommandService")
            .putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            .putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", script))
            .putExtra("com.termux.RUN_COMMAND_WORKDIR", HOME)
            .putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            .putExtra("com.termux.RUN_COMMAND_PENDING_INTENT", result)
        context.startService(intent)
    }
}

class ServerStartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val result = intent.getBundleExtra("result") ?: return
        val internalError = result.getInt("err", -1) != -1
        val exit = result.getInt("exitCode", 0)
        if (!internalError && exit == 0) return
        val why = listOf(result.getString("errmsg"), result.getString("stderr"), result.getString("stdout"))
            .firstOrNull { !it.isNullOrBlank() }
            ?.trim()
            ?.lines()
            ?.lastOrNull()
            ?: "exit code $exit"
        context.repository.reportError("Couldn't start codex app-server in Termux: $why")
    }
}
