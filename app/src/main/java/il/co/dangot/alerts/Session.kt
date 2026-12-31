package il.co.dangot.alerts

import android.app.NotificationManager
import android.content.Context
import android.content.Intent

/** Logging out (or resetting the technician) stops everything that belongs to the old name on this phone. */
object Session {
    fun logout(c: Context) {
        Prefs.clearTech(c)
        Reminder.stopAll(c)
        try { c.stopService(Intent(c, AlertService::class.java)) } catch (_: Exception) {}
        try { c.getSystemService(NotificationManager::class.java).cancelAll() } catch (_: Exception) {}
    }
}
