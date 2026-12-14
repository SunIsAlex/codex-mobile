package app.codexmobile.notify

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import app.codexmobile.repository

class CancelReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val threadId = intent.getStringExtra(EXTRA_THREAD_ID) ?: return
        context.repository.interruptTurn(threadId)
    }

    companion object {
        const val EXTRA_THREAD_ID = "thread_id"
    }
}
