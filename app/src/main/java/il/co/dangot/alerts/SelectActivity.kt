package il.co.dangot.alerts

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Toast
import android.text.InputType
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat

/** First-run screen: pick your name once. After registering, the choice is locked. */
class SelectActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // already registered -> go straight to the main app
        if (Prefs.tech(this) != null) { goMain(); return }
        setContentView(R.layout.activity_select)

        val spinner = findViewById<Spinner>(R.id.tech_spinner)
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, Const.TECHS)

        findViewById<Button>(R.id.register_btn).setOnClickListener {
            val tech = spinner.selectedItem as String
            if (tech == Const.MANAGER) askManagerPassword { register(tech) } else register(tech)
        }
    }

    /** Manager login: the main manager ("מנהל ראשי") with the GitHub password, or a user the main manager created. */
    private fun askManagerPassword(onOk: () -> Unit) {
        val user = EditText(this)
        user.inputType = InputType.TYPE_CLASS_TEXT
        user.hint = "שם משתמש (ריק = ${Managers.ADMIN})"
        val pass = EditText(this)
        pass.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        pass.hint = "סיסמה"
        val pad = (20 * resources.displayMetrics.density).toInt()
        val wrap = LinearLayout(this); wrap.orientation = LinearLayout.VERTICAL; wrap.setPadding(pad, pad / 2, pad, 0)
        wrap.addView(user); wrap.addView(pass)
        AlertDialog.Builder(this)
            .setTitle("כניסת מנהל")
            .setView(wrap)
            .setPositiveButton("כניסה") { _, _ ->
                val u = user.text.toString().trim().ifBlank { Managers.ADMIN }
                val p = pass.text.toString()
                if (u == Managers.ADMIN || u == Const.MANAGER) {
                    if (!Managers.adminConfigured()) { toast("לא הוגדרה סיסמת מנהל בגרסה הזו"); return@setPositiveButton }
                    if (Managers.checkAdmin(p)) { Prefs.setMgrUser(this, Managers.ADMIN); onOk() } else toast("סיסמה שגויה")
                    return@setPositiveButton
                }
                Thread {
                    val ok = Managers.check(u, p)
                    runOnUiThread {
                        when (ok) {
                            true -> { Prefs.setMgrUser(this, u); onOk() }
                            false -> toast("שם משתמש או סיסמה שגויים")
                            null -> toast("אין חיבור לשרת, נסה שוב")
                        }
                    }
                }.start()
            }
            .setNegativeButton("ביטול", null)
            .show()
    }

    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    private fun register(tech: String) {
        run {
            Prefs.setTech(this, tech)
            requestPermissions()
            requestOverlay()
            requestBatteryExemption()
            startService()
            goMain()
        }
    }

    private fun goMain() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private fun requestPermissions() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        if (Build.VERSION.SDK_INT >= 34) {
            val nm = getSystemService(NotificationManager::class.java)
            if (nm != null && !nm.canUseFullScreenIntent()) {
                try {
                    startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName")))
                } catch (_: Exception) {}
            }
        }
    }

    private fun requestOverlay() {
        try {
            if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) {
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
        } catch (_: Exception) {}
    }

    @SuppressLint("BatteryLife")
    private fun requestBatteryExemption() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            if (!pm.isIgnoringBatteryOptimizations(packageName)) {
                startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
            }
        } catch (_: Exception) {}
    }

    private fun startService() {
        ContextCompat.startForegroundService(this, Intent(this, AlertService::class.java))
    }
}
