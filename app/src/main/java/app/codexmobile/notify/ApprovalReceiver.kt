package app.codexmobile.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import app.codexmobile.repository

class ApprovalReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val requestId = intent.getStringExtra(EXTRA_REQUEST_ID) ?: return
        val decision = intent.getStringExtra(EXTRA_DECISION) ?: return
        val notifId = intent.getIntExtra(EXTRA_NOTIF_ID, -1)
        context.repository.respondApproval(requestId, decision)
        if (notifId != -1) {
            runCatching { NotificationManagerCompat.from(context).cancel(notifId) }
        }
    }

    companion object {
        const val EXTRA_REQUEST_ID = "request_id"
        const val EXTRA_DECISION = "decision"
        const val EXTRA_NOTIF_ID = "notif_id"
    }
}
