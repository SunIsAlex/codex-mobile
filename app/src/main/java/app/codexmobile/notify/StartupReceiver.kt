package app.codexmobile.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.codexmobile.repository

class StartupReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            val repo = context.repository
            if (repo.settings.isConfigured() && repo.settings.reviveServer) {
                CodexService.start(context)
            }
        }
    }
}
