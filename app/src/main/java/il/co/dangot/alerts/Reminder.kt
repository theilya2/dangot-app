package il.co.dangot.alerts

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Re-rings an alert on the technician's phone until he taps "אישור קבלה".
 * Every 10 minutes (5 for urgent / SLA 4 alerts) the alert fires again, as long as
 * it was not acknowledged here and is still waiting in Firebase /notify/<tech>/<id>
 * (acknowledged on another device or removed by the dispatcher = stop).
 */
object Reminder {
    private const val NORMAL_MS = 10 * 60_000L
    private const val URGENT_MS = 5 * 60_000L
    private const val ACTION = "il.co.dangot.alerts.REMIND"

    private fun prefs(c: Context) = c.getSharedPreferences("dangot_pending", Context.MODE_PRIVATE)

    private fun intervalFor(title: String) = if (title.contains("דחוף")) URGENT_MS else NORMAL_MS

    /** Called when an alert first arrives. Remembers it and schedules the first reminder. */
    fun start(c: Context, id: String, title: String, text: String, data: String = "") {
        if (id.isEmpty() || id.startsWith("test")) return
        if (prefs(c).contains(id)) return
        val o = JSONObject().put("title", title).put("text", text).put("data", data).put("sent", System.currentTimeMillis())
        prefs(c).edit().putString(id, o.toString()).apply()
        schedule(c, id, intervalFor(title))
    }

    /** Called when the technician acknowledges. Stops the reminders. */
    fun stop(c: Context, id: String) {
        if (id.isEmpty()) return
        prefs(c).edit().remove(id).apply()
        try { c.getSystemService(AlarmManager::class.java).cancel(pi(c, id)) } catch (_: Exception) {}
    }

    /** Logout: drop every waiting alert and its alarm. */
    fun stopAll(c: Context) {
        for (id in prefs(c).all.keys.toList()) stop(c, id)
    }

    /** After a reboot alarms are lost: re-schedule every alert still waiting. */
    fun rescheduleAll(c: Context) {
        for (id in prefs(c).all.keys) schedule(c, id, 60_000L)
    }

    private fun pi(c: Context, id: String): PendingIntent {
        val i = Intent(c, ReminderReceiver::class.java).setAction(ACTION).putExtra("id", id)
        return PendingIntent.getBroadcast(
            c, id.hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    private fun schedule(c: Context, id: String, delay: Long) {
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        val at = System.currentTimeMillis() + delay
        try {
            if (Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi(c, id))
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi(c, id))
            }
        } catch (_: Exception) {
            try { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi(c, id)) } catch (_: Exception) {}
        }
    }

    internal fun onAlarm(c: Context, id: String) {
        val raw = prefs(c).getString(id, null) ?: return // already acknowledged
        val tech = Prefs.tech(c) ?: run { stop(c, id); return }
        val o = try { JSONObject(raw) } catch (_: Exception) { stop(c, id); return }
        // still waiting in Firebase? (null = acked elsewhere or removed by the dispatcher)
        var gone = false
        try {
            val client = OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
            val url = Const.DB + "/notify/" + Uri.encode(tech) + "/" + Uri.encode(id) + ".json"
            client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                if (r.isSuccessful && (r.body?.string()?.trim() ?: "") == "null") gone = true
            }
        } catch (_: Exception) {} // no network: remind anyway
        if (gone) {
            stop(c, id)
            try { c.getSystemService(NotificationManager::class.java).cancel(id.hashCode()) } catch (_: Exception) {}
            return
        }
        val title = o.optString("title", "התראה")
        val sentAt = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(o.optLong("sent")))
        val text = o.optString("text", "") + "\n\nההודעה נשלחה ב-" + sentAt + ". בחר תשובה."
        val data = try { JSONObject(o.optString("data", "").ifBlank { "{}" }) } catch (_: Exception) { JSONObject() }
        data.put("origTitle", title).put("origText", o.optString("text", ""))
        Alerts.fire(c, id, "עוד לא אישרת הודעה", text, data.toString())
        schedule(c, id, intervalFor(title))
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val id = intent?.getStringExtra("id") ?: return
        val pending = goAsync()
        Thread {
            try { Reminder.onAlarm(context.applicationContext, id) } finally { pending.finish() }
        }.start()
    }
}
