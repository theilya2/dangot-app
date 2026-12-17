package il.co.dangot.alerts

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat

/** Shows the full-screen, ringing alert. Shared by AlertService and the reminder receiver. */
object Alerts {
    fun fire(ctx: Context, id: String, title: String, text: String, data: String = "") {
        val intent = Intent(ctx, AlertActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("id", id)
            putExtra("text", text)
            putExtra("title", title)
            putExtra("data", data)
        }
        // direct launch (works when app foreground, or with draw-over-other-apps permission)
        try { ctx.startActivity(intent) } catch (_: Exception) {}
        val fsPi = PendingIntent.getActivity(
            ctx, id.hashCode(), intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notif = NotificationCompat.Builder(ctx, "alert")
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setFullScreenIntent(fsPi, true)
            .setAutoCancel(true)
            .setOngoing(true)
            .build()
        ctx.getSystemService(NotificationManager::class.java).notify(id.hashCode(), notif)
    }
}
