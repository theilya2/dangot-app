package il.co.dangot.alerts

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Checks Firebase /appversion for a newer build and, if found, downloads the
 * APK and launches the system installer. The repo's CI writes /appversion on
 * every build: {"versionCode":N,"versionName":"x","url":"<apk url>","notes":"..."}.
 */
object Updater {

    private const val TAG = "DangotUpdater"
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private const val AUTO_EVERY_MS = 3 * 3600_000L
    private const val NOTIF_ID = 7001

    /**
     * Automatic check: at most every 3 hours from the background service, every time the app opens.
     * Downloads a newer version by itself and asks the technician for one tap to install.
     */
    fun auto(ctx: Context) {
        val p = ctx.getSharedPreferences("dangot_update", Context.MODE_PRIVATE)
        val now = System.currentTimeMillis()
        if (ctx !is Activity && now - p.getLong("last", 0L) < AUTO_EVERY_MS) return
        p.edit().putLong("last", now).apply()
        Thread {
            try {
                val body = client.newCall(Request.Builder().url("${Const.DB}/appversion.json").build())
                    .execute().use { r -> if (r.isSuccessful) r.body?.string() else null } ?: return@Thread
                if (body.isBlank() || body == "null") return@Thread
                val j = JSONObject(body)
                val remoteCode = j.optInt("versionCode", 0)
                val apkUrl = j.optString("url", "")
                if (remoteCode <= BuildConfig.VERSION_CODE || apkUrl.isEmpty()) {
                    try { ctx.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID) } catch (_: Exception) {}
                    return@Thread
                }
                val dir = File(ctx.cacheDir, "updates")
                var apk = File(dir, "dangot-update.apk")
                if (p.getInt("downloaded", 0) != remoteCode || !apk.exists()) {
                    apk = download(ctx, apkUrl) ?: return@Thread
                    p.edit().putInt("downloaded", remoteCode).apply()
                }
                if (ctx is Activity) install(ctx, apk) else notifyReady(ctx, apk, j.optString("versionName", ""))
            } catch (e: Exception) {
                Log.e(TAG, "auto update failed", e)
            }
        }.start()
    }

    private fun notifyReady(ctx: Context, apk: File, name: String) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel("update") == null) {
            nm.createNotificationChannel(NotificationChannel("update", "עדכוני אפליקציה", NotificationManager.IMPORTANCE_HIGH))
        }
        val tap = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ctx.packageManager.canRequestPackageInstalls()) {
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        } else {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
            Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val pi = PendingIntent.getActivity(ctx, NOTIF_ID, tap, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(ctx, "update")
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("עדכון לאפליקציה מוכן" + if (name.isNotBlank()) " ($name)" else "")
            .setContentText("לחץ כאן ואז \"התקן\"")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIF_ID, n)
    }

    /** @param manual true when the user tapped "check for update" (show toasts even when up to date). */
    fun check(ctx: Context, manual: Boolean) {
        Thread {
            try {
                val url = "${Const.DB}/appversion.json"
                val req = Request.Builder().url(url).build()
                val body = client.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) { toast(ctx, manual, "בדיקת עדכון נכשלה (${r.code})"); return@Thread }
                    r.body?.string()
                } ?: return@Thread
                if (body.isBlank() || body == "null") { toast(ctx, manual, "אין מידע על גרסה"); return@Thread }

                val j = JSONObject(body)
                val remoteCode = j.optInt("versionCode", 0)
                val apkUrl = j.optString("url", "")
                val notes = j.optString("notes", "")
                val local = BuildConfig.VERSION_CODE

                if (remoteCode <= local || apkUrl.isEmpty()) {
                    toast(ctx, manual, "האפליקציה מעודכנת (גרסה $local)")
                    return@Thread
                }

                toast(ctx, true, "מוריד עדכון… $notes")
                val apk = download(ctx, apkUrl) ?: run { toast(ctx, true, "הורדת העדכון נכשלה"); return@Thread }
                install(ctx, apk)
            } catch (e: Exception) {
                Log.e(TAG, "update check failed", e)
                toast(ctx, manual, "שגיאה בבדיקת עדכון")
            }
        }.start()
    }

    private fun download(ctx: Context, url: String): File? {
        return try {
            val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val out = File(dir, "dangot-update.apk")
            val req = Request.Builder().url(url).build()
            client.newCall(req).execute().use { r ->
                if (!r.isSuccessful) return null
                r.body?.byteStream()?.use { input ->
                    out.outputStream().use { input.copyTo(it) }
                } ?: return null
            }
            out
        } catch (e: Exception) {
            Log.e(TAG, "download failed", e)
            null
        }
    }

    private fun install(ctx: Context, apk: File) {
        // Android O+: the app needs permission to install from unknown sources.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !ctx.packageManager.canRequestPackageInstalls()) {
            toast(ctx, true, "אשר התקנה ממקור זה, וחזור לאפליקציה כדי להתקין את העדכון")
            try {
                val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(i)
            } catch (_: Exception) {}
            return
        }
        try {
            val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", apk)
            val i = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(i)
        } catch (e: Exception) {
            Log.e(TAG, "install launch failed", e)
            toast(ctx, true, "לא ניתן לפתוח את המתקין")
        }
    }

    private fun toast(ctx: Context, show: Boolean, msg: String) {
        if (!show) return
        if (ctx is Activity) ctx.runOnUiThread { Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show() }
        else android.os.Handler(ctx.mainLooper).post { Toast.makeText(ctx, msg, Toast.LENGTH_LONG).show() }
    }
}
