package il.co.dangot.alerts

import android.app.NotificationManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONObject

class AlertActivity : AppCompatActivity() {

    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var alertId: String = ""
    private var origTitle: String = ""
    private var origText: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
            WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
            WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
            WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
        )

        setContentView(R.layout.activity_alert)

        alertId = intent.getStringExtra("id") ?: ""
        val title = intent.getStringExtra("title") ?: "התראה"
        val text = intent.getStringExtra("text") ?: "קריאה חדשה"

        findViewById<TextView>(R.id.alert_title).text = title
        findViewById<TextView>(R.id.alert_text).text = text

        val data = try { JSONObject(intent.getStringExtra("data").orEmpty().ifBlank { "{}" }) } catch (_: Exception) { JSONObject() }
        origTitle = data.optString("origTitle", "").ifBlank { title }
        origText = data.optString("origText", "").ifBlank { text }
        val details = Cases.details(data)
        if (details.isNotBlank()) findViewById<TextView>(R.id.alert_details).apply { this.text = details; visibility = View.VISIBLE }
        val address = data.optString("address", "")
        if (address.isNotBlank()) findViewById<Button>(R.id.alert_waze).apply {
            visibility = View.VISIBLE
            setOnClickListener { Cases.waze(this@AlertActivity, address) }
        }

        findViewById<Button>(R.id.alert_ack).setOnClickListener { answer(History.OK) }
        findViewById<Button>(R.id.alert_no).setOnClickListener { answer(History.NO) }
        findViewById<Button>(R.id.alert_coord).setOnClickListener { answer(History.COORD) }
        if (Prefs.tech(this) == Const.MANAGER) {
            // the manager only confirms he saw it
            findViewById<View>(R.id.alert_other).visibility = View.GONE
            findViewById<Button>(R.id.alert_ack).text = "✓ ראיתי"
        }

        startAlarm()
    }

    private fun startAlarm() {
        try {
            var uri: Uri? = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            if (uri == null) uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            player = MediaPlayer().apply {
                setDataSource(this@AlertActivity, uri!!)
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                isLooping = true
                prepare()
                start()
            }
        } catch (_: Exception) {}
        try {
            vibrator = getSystemService(Vibrator::class.java)
            if (Build.VERSION.SDK_INT >= 26) {
                vibrator?.vibrate(
                    VibrationEffect.createWaveform(longArrayOf(0, 600, 400), 0)
                )
            } else {
                @Suppress("DEPRECATION")
                vibrator?.vibrate(longArrayOf(0, 600, 400), 0)
            }
        } catch (_: Exception) {}
    }

    private fun stopAlarm() {
        try { player?.stop(); player?.release() } catch (_: Exception) {}
        player = null
        try { vibrator?.cancel() } catch (_: Exception) {}
    }

    private fun answer(reply: String) {
        stopAlarm()
        try {
            getSystemService(NotificationManager::class.java).cancel(alertId.hashCode())
        } catch (_: Exception) {}
        History.reply(this, alertId, origTitle, origText, reply)
        finish()
    }

    override fun onDestroy() {
        stopAlarm()
        super.onDestroy()
    }

    @Suppress("OVERRIDE_DEPRECATION", "MissingSuperCall")
    override fun onBackPressed() {
        // require an explicit answer — ignore back button
    }
}
