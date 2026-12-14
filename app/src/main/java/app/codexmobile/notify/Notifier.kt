package app.codexmobile.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.codexmobile.MainActivity
import app.codexmobile.R
import app.codexmobile.data.PendingInteraction

object Notifier {
    const val CHANNEL_SERVICE = "codex_service"
    const val CHANNEL_PROGRESS = "codex_progress"
    const val CHANNEL_APPROVAL = "codex_approval"

    const val SERVICE_NOTIF_ID = 1001
    const val PROGRESS_NOTIF_ID = 1002
    private const val APPROVAL_ID_BASE = 2000

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_SERVICE, "Codex connection", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Keeps the WebSocket connection to codex app-server alive"
                setShowBadge(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_PROGRESS, "Codex progress", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shows running Codex tasks and completion alerts"
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_APPROVAL, "Approvals & questions", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Interactive command/file approvals and questions from Codex"
            },
        )
    }

    fun buildServiceNotification(context: Context, statusText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(context, CHANNEL_SERVICE)
            .setSmallIcon(R.drawable.ic_terminal)
            .setContentTitle("Codex Mobile")
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openIntent)
            .build()
    }

    fun showRunningProgress(context: Context, threadId: String, title: String, detail: String) {
        val openIntent = PendingIntent.getActivity(
            context,
            threadId.hashCode(),
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_THREAD_ID, threadId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopIntent = PendingIntent.getBroadcast(
            context,
            threadId.hashCode() + 1,
            Intent(context, CancelReceiver::class.java).putExtra(CancelReceiver.EXTRA_THREAD_ID, threadId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_terminal)
            .setContentTitle(title.ifBlank { "Codex working…" })
            .setContentText(detail.ifBlank { "Running turn…" })
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(R.drawable.ic_stop, "Interrupt", stopIntent)

        if (Build.VERSION.SDK_INT >= 36) {
            runCatching { builder.setRequestPromotedOngoing(true) }
        }
        runCatching { NotificationManagerCompat.from(context).notify(PROGRESS_NOTIF_ID, builder.build()) }
    }

    fun clearRunningProgress(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(PROGRESS_NOTIF_ID) }
    }

    fun showApprovalNotification(context: Context, interaction: PendingInteraction) {
        val notifId = APPROVAL_ID_BASE + (interaction.requestId.hashCode() and 0x7FFF)
        val openIntent = PendingIntent.getActivity(
            context,
            notifId,
            Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_THREAD_ID, interaction.threadId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val allowIntent = PendingIntent.getBroadcast(
            context,
            notifId + 10000,
            Intent(context, ApprovalReceiver::class.java)
                .putExtra(ApprovalReceiver.EXTRA_REQUEST_ID, interaction.requestId)
                .putExtra(ApprovalReceiver.EXTRA_DECISION, "accept")
                .putExtra(ApprovalReceiver.EXTRA_NOTIF_ID, notifId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val denyIntent = PendingIntent.getBroadcast(
            context,
            notifId + 20000,
            Intent(context, ApprovalReceiver::class.java)
                .putExtra(ApprovalReceiver.EXTRA_REQUEST_ID, interaction.requestId)
                .putExtra(ApprovalReceiver.EXTRA_DECISION, "decline")
                .putExtra(ApprovalReceiver.EXTRA_NOTIF_ID, notifId),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_APPROVAL)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(interaction.title)
            .setContentText(interaction.subtitle)
            .setStyle(NotificationCompat.BigTextStyle().bigText(interaction.subtitle))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openIntent)

        if (interaction.questions.isEmpty()) {
            builder
                .addAction(R.drawable.ic_check, "Allow", allowIntent)
                .addAction(R.drawable.ic_x, "Deny", denyIntent)
        }

        runCatching { NotificationManagerCompat.from(context).notify(notifId, builder.build()) }
    }

    fun dismissApproval(context: Context, requestId: String) {
        val notifId = APPROVAL_ID_BASE + (requestId.hashCode() and 0x7FFF)
        runCatching { NotificationManagerCompat.from(context).cancel(notifId) }
    }
}
