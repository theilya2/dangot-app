package il.co.dangot.alerts

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import java.io.File
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()

    private lateinit var content: LinearLayout
    private lateinit var progress: ProgressBar
    private lateinit var title: TextView
    private var tab = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val tech = Prefs.tech(this)
        if (tech == null) { startActivity(Intent(this, SelectActivity::class.java)); finish(); return }

        setContentView(R.layout.activity_main)
        ContextCompat.startForegroundService(this, Intent(this, AlertService::class.java))

        content = findViewById(R.id.content)
        progress = findViewById(R.id.progress)
        title = findViewById(R.id.topbar_title)
        val isMgr = tech == Const.MANAGER
        findViewById<TextView>(R.id.topbar_tech).text =
            if (isMgr) "מנהל · " + (Prefs.mgrUser(this) ?: Managers.ADMIN) else tech

        findViewById<View>(R.id.rail_sched).setOnClickListener { select(0) }
        findViewById<View>(R.id.rail_notif).setOnClickListener { select(1) }
        findViewById<View>(R.id.rail_upd).setOnClickListener { select(2) }
        findViewById<View>(R.id.rail_hist).setOnClickListener { select(3) }
        findViewById<View>(R.id.rail_mgr).setOnClickListener { select(4) }
        findViewById<View>(R.id.rail_exp).setOnClickListener { select(5) }
        findViewById<View>(R.id.rail_users).setOnClickListener { select(6) }
        if (isMgr) {
            // Manager screen is separate: no technician schedule or history, only manager things.
            findViewById<View>(R.id.rail_sched).visibility = View.GONE
            findViewById<View>(R.id.rail_hist).visibility = View.GONE
            findViewById<View>(R.id.rail_mgr).visibility = View.VISIBLE
            if (Prefs.isAdmin(this)) findViewById<View>(R.id.rail_users).visibility = View.VISIBLE
            checkMgrStillExists()
        }
        History.prune(this)
        Updater.auto(this)

        select(if (tech == Const.MANAGER) 4 else 0)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun select(which: Int) {
        tab = which
        // rail highlight
        val ids = intArrayOf(R.id.rail_sched, R.id.rail_notif, R.id.rail_upd, R.id.rail_hist, R.id.rail_mgr, R.id.rail_exp, R.id.rail_users)
        for (i in ids.indices) {
            findViewById<View>(ids[i]).setBackgroundColor(
                if (i == which) Color.parseColor("#E8EEFB") else Color.TRANSPARENT
            )
        }
        content.removeAllViews()
        when (which) {
            0 -> { title.text = "הלו״ז שלי"; loadSchedule() }
            1 -> { title.text = if (Prefs.tech(this) == Const.MANAGER) "תשובות מטכנאים" else "התראות שלי"; loadNotifications() }
            2 -> { title.text = "עדכונים"; showUpdates() }
            3 -> { title.text = "היסטוריית הודעות"; loadHistory() }
            4 -> { title.text = "מי סימן מה על כל קריאה"; loadManager() }
            5 -> { title.text = if (Prefs.tech(this) == Const.MANAGER) "דוח הוצאות" else "הוצאות"; showExpenseForm() }
            6 -> { title.text = "משתמשי מנהל"; showUsers() }
        }
    }

    private fun msg(text: String) {
        content.removeAllViews()
        val tv = TextView(this)
        tv.text = text; tv.textSize = 15f
        tv.setTextColor(Color.parseColor("#55606C")); tv.setPadding(dp(8), dp(28), dp(8), dp(8))
        content.addView(tv)
    }

    // ---------------- Schedule tab ----------------

    private data class Contact(val label: String, val phone: String?)
    private data class Case(
        val idx: String, val caseId: String, val type: String, val sla: String,
        val customer: String, val address: String, val contacts: List<Contact>
    )

    private fun fetchSchedule(node: String, tech: String): Triple<String, Long, String?> {
        val o = Api.getObj(Api.url(node)) ?: return Triple("", 0L, null)
        return Triple(o.optString("date", ""), o.optLong("at", 0L), o.optJSONObject("techs")?.optString(tech, ""))
    }

    private fun loadSchedule() {
        val tech = Prefs.tech(this) ?: return
        progress.visibility = View.VISIBLE
        Thread {
            val today = fetchSchedule("schedule", tech)
            val tomorrow = fetchSchedule("scheduleTomorrow", tech)
            runOnUiThread {
                progress.visibility = View.GONE
                if (tab != 0) return@runOnUiThread
                content.removeAllViews()
                addSub(buildSub(today.first, today.second))
                showDay(today.third, "אין לך קריאות להיום 👍\nהלו״ז מתעדכן כשהיומן נדחף מהמוקד.")
                val tr = tomorrow.third
                if (!tr.isNullOrBlank() && tr != "null") {
                    val h = TextView(this)
                    h.text = "מחר" + if (tomorrow.first.isNotBlank()) " · " + tomorrow.first else ""
                    h.textSize = 17f; h.setTypeface(null, Typeface.BOLD); h.setTextColor(Color.parseColor("#0D3B66"))
                    h.setPadding(dp(4), dp(18), dp(4), dp(8))
                    content.addView(h)
                    showDay(tr, "")
                }
            }
        }.start()
    }

    private fun showDay(text: String?, emptyMsg: String) {
        if (text.isNullOrBlank() || text == "null") {
            if (emptyMsg.isEmpty()) return
            val tv = TextView(this); tv.text = emptyMsg
            tv.textSize = 15f; tv.setTextColor(Color.parseColor("#55606C")); tv.setPadding(dp(8), dp(16), dp(8), dp(8))
            content.addView(tv); return
        }
        val cases = parse(text)
        if (cases.isEmpty()) {
            val tv = TextView(this); tv.text = stripTags(text); tv.textSize = 15f
            tv.setTextColor(Color.parseColor("#55606C")); tv.setPadding(dp(8), dp(8), dp(8), dp(8))
            content.addView(tv); return
        }
        for (c in cases) content.addView(card(c))
    }

    private fun addSub(s: String) {
        if (s.isBlank()) return
        val tv = TextView(this); tv.text = s; tv.textSize = 13f
        tv.setTextColor(Color.parseColor("#78808C")); tv.setPadding(dp(4), 0, dp(4), dp(8))
        content.addView(tv)
    }

    private fun buildSub(date: String, at: Long): String {
        val p = ArrayList<String>()
        if (date.isNotBlank()) p.add(date)
        if (at > 0) p.add("עודכן " + SimpleDateFormat("HH:mm", Locale.US).format(Date(at)))
        return p.joinToString(" · ")
    }

    private fun stripTags(s: String): String = s
        .replace("<b>", "").replace("</b>", "").replace("<i>", "").replace("</i>", "")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")
        .replace("&lt;", "<").replace("&gt;", ">")

    private val phoneRe = Regex("0\\d[\\d\\- ]{6,10}\\d")

    private fun parse(rawText: String): List<Case> {
        val lines = stripTags(rawText).split("\n")
        val out = ArrayList<Case>()
        var idx = ""; var caseId = ""; var type = ""; var sla = ""
        var customer = ""; var address = ""; var contacts = ArrayList<Contact>(); var open = false
        val headRe = Regex("^(\\d+)\\.\\s*(\\S+)\\s*—\\s*(.*)$")
        fun flush() {
            if (open && caseId.isNotBlank()) out.add(Case(idx, caseId, type, sla, customer, address, ArrayList(contacts)))
            idx = ""; caseId = ""; type = ""; sla = ""; customer = ""; address = ""; contacts = ArrayList(); open = false
        }
        for (line in lines) {
            val t = line.trim(); val m = headRe.find(t)
            when {
                m != null -> {
                    flush(); open = true; idx = m.groupValues[1]; caseId = m.groupValues[2]
                    val rest = m.groupValues[3].split("·").map { it.trim() }
                    type = rest.getOrElse(0) { "" }; sla = rest.getOrElse(1) { "" }
                }
                t.startsWith("👤") -> customer = t.removePrefix("👤").trim()
                t.startsWith("📍") -> address = t.removePrefix("📍").trim()
                t.startsWith("🧑") || t.startsWith("🏢") -> {
                    val emoji = t.substring(0, 2); var rest = t.substring(2).trim()
                    val ph = phoneRe.find(rest)?.value?.filter { it.isDigit() }
                    rest = rest.replace("📞", "").replace(phoneRe, "").replace("·", "").trim()
                    contacts.add(Contact("$emoji $rest".trim(), ph))
                }
            }
        }
        flush(); return out
    }

    private fun slaColor(sla: String, type: String): Int = when {
        sla.contains("4") && !sla.contains("24") && !sla.contains("48") -> Color.parseColor("#E53935")
        sla.contains("24") -> Color.parseColor("#F57C00")
        sla.contains("48") -> Color.parseColor("#2E7D32")
        type.contains("התקנה") -> Color.parseColor("#1565C0")
        else -> Color.parseColor("#607D8B")
    }

    private fun card(c: Case): View {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.setBackgroundResource(R.drawable.card_bg)
        card.setPadding(dp(14), dp(12), dp(14), dp(12))
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(10); card.layoutParams = lp

        val titleRow = LinearLayout(this)
        titleRow.orientation = LinearLayout.HORIZONTAL; titleRow.gravity = Gravity.CENTER_VERTICAL
        val cid = TextView(this)
        cid.text = "${c.idx}. ${c.caseId}"; cid.setTextColor(Color.parseColor("#0D3B66"))
        cid.setTypeface(null, Typeface.BOLD); cid.textSize = 17f
        cid.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        titleRow.addView(cid)
        val badgeText = listOf(c.type, c.sla).filter { it.isNotBlank() }.joinToString(" · ")
        if (badgeText.isNotBlank()) {
            val badge = TextView(this)
            badge.text = badgeText; badge.setTextColor(Color.WHITE); badge.textSize = 12f
            badge.setTypeface(null, Typeface.BOLD); badge.setPadding(dp(10), dp(4), dp(10), dp(4))
            val bg = resources.getDrawable(R.drawable.badge_bg, theme).mutate()
            bg.setTint(slaColor(c.sla, c.type)); badge.background = bg
            titleRow.addView(badge)
        }
        card.addView(titleRow)

        if (c.customer.isNotBlank()) card.addView(line("👤", c.customer, false, null))
        if (c.address.isNotBlank()) card.addView(line("📍", c.address, true) {
            try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(c.address)))) } catch (_: Exception) {}
        })
        for (ct in c.contacts) card.addView(contactRow(ct))
        return card
    }

    private fun line(emoji: String, text: String, linkish: Boolean, onClick: (() -> Unit)?): TextView {
        val tv = TextView(this)
        tv.text = "$emoji  $text"; tv.textSize = 14.5f
        tv.setTextColor(if (linkish) Color.parseColor("#1565C0") else Color.parseColor("#2A2F36"))
        tv.setPadding(0, dp(6), 0, 0); tv.setLineSpacing(0f, 1.1f)
        if (onClick != null) tv.setOnClickListener { onClick() }
        return tv
    }

    private fun contactRow(ct: Contact): View {
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL; row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(0, dp(7), 0, 0)
        val name = TextView(this)
        name.text = ct.label + (if (ct.phone != null) "  ·  ${pretty(ct.phone)}" else "")
        name.textSize = 14.5f; name.setTextColor(Color.parseColor("#2A2F36"))
        name.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        row.addView(name)
        if (ct.phone != null) {
            val call = TextView(this)
            call.text = "📞 חייג"; call.textSize = 14f; call.setTypeface(null, Typeface.BOLD)
            call.setTextColor(Color.parseColor("#2E7D32")); call.setBackgroundResource(R.drawable.call_btn_bg)
            call.setPadding(dp(14), dp(7), dp(14), dp(7))
            call.setOnClickListener { try { startActivity(Intent(Intent.ACTION_DIAL, Uri.parse("tel:${ct.phone}"))) } catch (_: Exception) {} }
            row.addView(call)
        }
        return row
    }

    private fun pretty(p: String): String =
        if (p.length == 10 && p.startsWith("0")) "${p.substring(0, 3)}-${p.substring(3)}" else p

    // ---------------- Notifications tab ----------------

    private fun loadNotifications() {
        val tech = Prefs.tech(this) ?: return
        progress.visibility = View.VISIBLE
        Thread {
            val items = ArrayList<Pair<String, JSONObject>>()
            try {
                val url = "${Const.DB}/notify/${Uri.encode(tech)}.json"
                client.newCall(Request.Builder().url(url).build()).execute().use { r ->
                    val b = r.body?.string()
                    if (r.isSuccessful && !b.isNullOrBlank() && b != "null") {
                        val o = JSONObject(b); val keys = o.keys()
                        while (keys.hasNext()) {
                            val k = keys.next(); val n = o.optJSONObject(k) ?: continue
                            items.add(k to n)
                        }
                    }
                }
            } catch (_: Exception) {}
            items.sortByDescending { it.second.optLong("ts", 0L) }
            runOnUiThread {
                progress.visibility = View.GONE
                if (tab != 1) return@runOnUiThread
                content.removeAllViews()
                val hint = TextView(this)
                hint.text = "קריאות שממתינות לתשובה. ענה/י על כל אחת כאן או בהתראה הקופצת."
                hint.textSize = 12.5f; hint.setTextColor(Color.parseColor("#9AA3AF")); hint.setPadding(dp(4), 0, dp(4), dp(8))
                content.addView(hint)
                if (items.isEmpty()) {
                    val tv = TextView(this); tv.text = "אין קריאות שממתינות לתשובה ✓"
                    tv.textSize = 15f; tv.setTextColor(Color.parseColor("#55606C")); tv.setPadding(dp(8), dp(16), dp(8), dp(8))
                    content.addView(tv); return@runOnUiThread
                }
                for ((id, n) in items) content.addView(notifCard(id, n))
            }
        }.start()
    }

    private fun answerNotification(id: String, title: String, text: String, reply: String) {
        if (id.isEmpty()) return
        try { getSystemService(android.app.NotificationManager::class.java).cancel(id.hashCode()) } catch (_: Exception) {}
        progress.visibility = View.VISIBLE
        History.reply(this, id, title, text, reply) { runOnUiThread { if (tab == 1) loadNotifications() } }
    }

    private fun notifCard(id: String, n: JSONObject): View {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL; card.setBackgroundResource(R.drawable.card_bg)
        card.setPadding(dp(14), dp(12), dp(14), dp(12))
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(10); card.layoutParams = lp

        val t = TextView(this)
        t.text = n.optString("title", "התראה"); t.setTypeface(null, Typeface.BOLD)
        t.textSize = 16f; t.setTextColor(Color.parseColor("#0D3B66"))
        card.addView(t)

        val body = n.optString("text", "")
        if (body.isNotBlank()) {
            val b = TextView(this); b.text = body; b.textSize = 14.5f
            b.setTextColor(Color.parseColor("#2A2F36")); b.setPadding(0, dp(6), 0, 0); b.setLineSpacing(0f, 1.12f)
            card.addView(b)
        }
        val details = Cases.details(n)
        if (details.isNotBlank()) {
            val dv = TextView(this); dv.text = details; dv.textSize = 14f; dv.setTypeface(null, Typeface.BOLD)
            dv.setTextColor(Color.parseColor("#0D3B66")); dv.setPadding(0, dp(6), 0, 0); dv.setLineSpacing(0f, 1.12f)
            card.addView(dv)
        }
        val address = n.optString("address", "")
        if (address.isNotBlank()) {
            val w = chip("🚗 Waze", "#33CCFF") { Cases.waze(this, address) }
            val wl = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            wl.topMargin = dp(8); w.layoutParams = wl
            card.addView(w)
        }
        val footer = LinearLayout(this)
        footer.orientation = LinearLayout.HORIZONTAL; footer.gravity = Gravity.CENTER_VERTICAL
        footer.setPadding(0, dp(10), 0, 0)
        val ts = n.optLong("ts", 0L)
        val d = TextView(this)
        d.text = if (ts > 0) SimpleDateFormat("HH:mm · dd/MM", Locale.US).format(Date(ts)) else ""
        d.textSize = 12f; d.setTextColor(Color.parseColor("#9AA3AF"))
        d.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        footer.addView(d)
        card.addView(footer)
        val answers = LinearLayout(this)
        answers.orientation = LinearLayout.HORIZONTAL; answers.setPadding(0, dp(8), 0, 0)
        val tTitle = n.optString("title", "התראה"); val tText = n.optString("text", "")
        val opts = if (Prefs.tech(this) == Const.MANAGER) listOf("✓ ראיתי" to History.OK)
            else listOf("✓ ${History.OK}" to History.OK, History.NO to History.NO, History.COORD to History.COORD)
        for ((label, reply) in opts) {
            val c = chip(label, replyColor(reply)) { answerNotification(id, tTitle, tText, reply) }
            val cl = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            cl.marginEnd = dp(6); c.layoutParams = cl
            answers.addView(c)
        }
        card.addView(answers)
        return card
    }

    private fun chip(label: String, color: String, onClick: () -> Unit): TextView {
        val t = TextView(this)
        t.text = label; t.textSize = 13.5f; t.setTypeface(null, Typeface.BOLD); t.gravity = Gravity.CENTER
        t.setTextColor(Color.WHITE); t.setPadding(dp(10), dp(8), dp(10), dp(8))
        val bg = resources.getDrawable(R.drawable.badge_bg, theme).mutate()
        bg.setTint(Color.parseColor(color)); t.background = bg
        t.setOnClickListener { onClick() }
        return t
    }

    // ---------------- History tab ----------------

    private fun hm(t: Long) = if (t > 0) SimpleDateFormat("HH:mm · dd/MM", Locale.US).format(Date(t)) else ""

    private fun replyColor(r: String) = when (r) {
        History.OK -> "#2E7D32"; History.NO -> "#B23A3A"; History.COORD -> "#B7791F"; else -> "#78808C"
    }

    private fun loadHistory() {
        val tech = Prefs.tech(this) ?: return
        progress.visibility = View.VISIBLE
        Thread {
            val items = ArrayList<Pair<String, JSONObject>>()
            Api.getObj(Api.url("history", tech))?.let { o ->
                val keys = o.keys()
                while (keys.hasNext()) { val k = keys.next(); o.optJSONObject(k)?.let { items.add(k to it) } }
            }
            items.sortByDescending { it.second.optLong("deliveredAt", it.second.optLong("ts", 0L)) }
            runOnUiThread {
                progress.visibility = View.GONE
                if (tab != 3) return@runOnUiThread
                content.removeAllViews()
                addSub("כל ההודעות שהגיעו לטלפון ב-30 הימים האחרונים")
                if (items.isEmpty()) { msg("עוד אין הודעות בהיסטוריה."); return@runOnUiThread }
                for ((_, h) in items.take(100)) content.addView(historyCard(null, h))
            }
        }.start()
    }

    private fun historyCard(tech: String?, h: JSONObject): View {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL; card.setBackgroundResource(R.drawable.card_bg)
        card.setPadding(dp(14), dp(10), dp(14), dp(10))
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(8); card.layoutParams = lp

        val head = LinearLayout(this); head.orientation = LinearLayout.HORIZONTAL; head.gravity = Gravity.CENTER_VERTICAL
        val t = TextView(this)
        t.text = (if (tech != null) "$tech · " else "") + h.optString("title", "התראה")
        t.textSize = 15f; t.setTypeface(null, Typeface.BOLD); t.setTextColor(Color.parseColor("#0D3B66"))
        t.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        head.addView(t)
        val reply = h.optString("reply", "")
        val delivered = h.optLong("deliveredAt", 0L)
        val status = when {
            reply.isNotBlank() -> reply
            delivered > 0 -> "ממתין לתשובה"
            else -> "לא הגיע לטלפון"
        }
        val badge = TextView(this)
        badge.text = status; badge.textSize = 12f; badge.setTypeface(null, Typeface.BOLD)
        badge.setTextColor(Color.WHITE); badge.setPadding(dp(10), dp(4), dp(10), dp(4))
        val bg = resources.getDrawable(R.drawable.badge_bg, theme).mutate()
        bg.setTint(Color.parseColor(if (reply.isNotBlank()) replyColor(reply) else if (delivered > 0) "#E0A800" else "#9AA3AF"))
        badge.background = bg
        head.addView(badge)
        card.addView(head)

        val details = Cases.details(h)
        val body = listOf(details, h.optString("text", "")).filter { it.isNotBlank() }.joinToString("\n")
        if (body.isNotBlank()) {
            val b = TextView(this); b.text = body; b.textSize = 13.5f; b.maxLines = 4
            b.setTextColor(Color.parseColor("#2A2F36")); b.setPadding(0, dp(4), 0, 0)
            card.addView(b)
        }
        val times = ArrayList<String>()
        h.optLong("ts", 0L).let { if (it > 0) times.add("נשלחה " + hm(it)) }
        if (delivered > 0) times.add("הגיעה " + hm(delivered))
        h.optLong("ackAt", 0L).let { if (it > 0) times.add("נענתה " + hm(it)) }
        if (times.isNotEmpty()) {
            val tv = TextView(this); tv.text = times.joinToString("  ·  "); tv.textSize = 12f
            tv.setTextColor(Color.parseColor("#78808C")); tv.setPadding(0, dp(6), 0, 0)
            card.addView(tv)
        }
        return card
    }

    // ---------------- Manager tab ----------------

    private val CASE_RE = Regex("\\b[A-Z]{1,4}\\d{5,}\\b")

    /** Call number of an alert: the diary's caseId field, else a number like SC26037764 in the title or text. */
    private fun caseOf(h: JSONObject): String {
        h.optString("caseId", "").trim().let { if (it.isNotBlank()) return it }
        CASE_RE.find(h.optString("title", ""))?.let { return it.value }
        CASE_RE.find(h.optString("text", ""))?.let { return it.value }
        return ""
    }

    private fun loadManager() {
        progress.visibility = View.VISIBLE
        Thread {
            val days = 7
            val cutoff = System.currentTimeMillis() - days * 24 * 3600_000L
            val rows = ArrayList<Pair<String, JSONObject>>()
            val hist = Api.getObj(Api.url("history"))
            val pending = Api.getObj(Api.url("notify"))
            val seen = HashSet<String>()
            for (tech in Const.TECHS) {
                if (tech == Const.MANAGER) continue
                hist?.optJSONObject(tech)?.let { o ->
                    val keys = o.keys()
                    while (keys.hasNext()) {
                        val k = keys.next(); val h = o.optJSONObject(k) ?: continue
                        if (h.optLong("ts", h.optLong("deliveredAt", 0L)) < cutoff) continue
                        seen.add("$tech/$k"); rows.add(tech to h)
                    }
                }
                // sent but never reached the phone
                pending?.optJSONObject(tech)?.let { o ->
                    val keys = o.keys()
                    while (keys.hasNext()) {
                        val k = keys.next(); val n = o.optJSONObject(k) ?: continue
                        if ("$tech/$k" in seen) continue
                        if (n.optLong("ts", 0L) in 1 until cutoff) continue
                        rows.add(tech to n)
                    }
                }
            }
            fun t(h: JSONObject) = h.optLong("ts", h.optLong("deliveredAt", 0L))
            fun needs(h: JSONObject) = h.optString("reply", "").let { it.isBlank() || it != History.OK }
            // group by call
            val groups = LinkedHashMap<String, MutableList<Pair<String, JSONObject>>>()
            for (r in rows) groups.getOrPut(caseOf(r.second)) { ArrayList() }.add(r)
            for (g in groups.values) g.sortByDescending { t(it.second) }
            val order = groups.entries.sortedWith(
                compareBy<Map.Entry<String, MutableList<Pair<String, JSONObject>>>> { if (it.key.isBlank()) 2 else if (it.value.any { r -> needs(r.second) }) 0 else 1 }
                    .thenByDescending { it.value.maxOf { r -> t(r.second) } })
            val calls = groups.keys.count { it.isNotBlank() }
            val attention = groups.filter { it.key.isNotBlank() && it.value.any { r -> needs(r.second) } }.size
            runOnUiThread {
                progress.visibility = View.GONE
                if (tab != 4) return@runOnUiThread
                content.removeAllViews()
                addSub("$days הימים האחרונים · $calls קריאות · $attention מהן עם תשובה חסרה, \"לא אגיע\" או \"צריך תאום\"")
                val refresh = chip("↻ רענון", "#0D3B66") { loadManager() }
                val rl = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                rl.bottomMargin = dp(10); refresh.layoutParams = rl
                content.addView(refresh)
                if (rows.isEmpty()) { msg("לא נשלחו הודעות לטכנאים ב-$days הימים האחרונים."); return@runOnUiThread }
                for ((cn, list) in order) content.addView(callCard(cn, list))
            }
        }.start()
    }

    /** One call: who got what about it and how each one answered, newest first. */
    private fun callCard(cn: String, list: List<Pair<String, JSONObject>>): View {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL; card.setBackgroundResource(R.drawable.card_bg)
        card.setPadding(dp(14), dp(10), dp(14), dp(10))
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(8); card.layoutParams = lp

        val first = list.first().second
        val head = TextView(this)
        head.text = if (cn.isBlank()) "הודעות בלי מספר קריאה"
            else "קריאה $cn" + first.optString("customer", "").let { if (it.isNotBlank()) " · $it" else "" }
        head.textSize = 15.5f; head.setTypeface(null, Typeface.BOLD); head.setTextColor(Color.parseColor("#0D3B66"))
        card.addView(head)
        first.optString("address", "").takeIf { it.isNotBlank() }?.let {
            val a = TextView(this); a.text = "📍 $it"; a.textSize = 12.5f; a.setTextColor(Color.parseColor("#55606C"))
            card.addView(a)
        }
        for ((tech, h) in list.take(20)) {
            val row = LinearLayout(this); row.orientation = LinearLayout.HORIZONTAL; row.gravity = Gravity.CENTER_VERTICAL
            row.setPadding(0, dp(8), 0, 0)
            val info = LinearLayout(this); info.orientation = LinearLayout.VERTICAL
            info.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            val who = TextView(this); who.text = tech; who.textSize = 14f; who.setTypeface(null, Typeface.BOLD)
            who.setTextColor(Color.parseColor("#2A2F36")); info.addView(who)
            val ttl = h.optString("title", "").replace(CASE_RE, "").replace(Regex("[·\\s]+$"), "").trim()
            val times = ArrayList<String>()
            if (ttl.isNotBlank()) times.add(ttl)
            h.optLong("ts", 0L).let { if (it > 0) times.add("נשלחה " + hm(it)) }
            h.optLong("ackAt", 0L).let { if (it > 0) times.add("נענתה " + hm(it)) }
            val sub = TextView(this); sub.text = times.joinToString(" · "); sub.textSize = 12f
            sub.setTextColor(Color.parseColor("#78808C")); info.addView(sub)
            row.addView(info)
            val reply = h.optString("reply", ""); val delivered = h.optLong("deliveredAt", 0L)
            val badge = TextView(this)
            badge.text = when { reply.isNotBlank() -> reply; delivered > 0 -> "לא ענה"; else -> "לא הגיע לטלפון" }
            badge.textSize = 12f; badge.setTypeface(null, Typeface.BOLD)
            badge.setTextColor(Color.WHITE); badge.setPadding(dp(10), dp(4), dp(10), dp(4))
            val bg = resources.getDrawable(R.drawable.badge_bg, theme).mutate()
            bg.setTint(Color.parseColor(if (reply.isNotBlank()) replyColor(reply) else if (delivered > 0) "#E0A800" else "#9AA3AF"))
            badge.background = bg
            row.addView(badge)
            card.addView(row)
        }
        return card
    }

    // ---------------- Manager users tab (main manager only) ----------------

    /** A manager user that the main manager removed is logged out on the next start. */
    private fun checkMgrStillExists() {
        val u = Prefs.mgrUser(this) ?: return
        if (u == Managers.ADMIN) return
        Thread {
            if (Managers.exists(u) == false) runOnUiThread {
                Toast.makeText(this, "המשתמש $u הוסר. צריך להתחבר מחדש.", Toast.LENGTH_LONG).show()
                Prefs.clearTech(this); startActivity(Intent(this, SelectActivity::class.java)); finish()
            }
        }.start()
    }

    private fun showUsers() {
        if (!Prefs.isAdmin(this)) { msg("רק המנהל הראשי מנהל משתמשים."); return }
        content.removeAllViews()
        addSub("משתמשים שתיצור כאן נכנסים כמנהל עם שם משתמש וסיסמה. הסיסמה נשמרת מוצפנת, ואפשר להסיר משתמש בכל רגע.")
        val form = LinearLayout(this)
        form.orientation = LinearLayout.VERTICAL; form.setBackgroundResource(R.drawable.card_bg)
        form.setPadding(dp(16), dp(14), dp(16), dp(14))
        val flp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        flp.bottomMargin = dp(12); form.layoutParams = flp
        form.addView(label("משתמש חדש"))
        val name = field("שם משתמש", InputType.TYPE_CLASS_TEXT)
        val pass = field("סיסמה (לפחות 6 תווים)", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val pass2 = field("סיסמה שוב", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        form.addView(name); form.addView(pass); form.addView(pass2)
        val add = Button(this); add.text = "➕ צור משתמש"; add.setTextColor(Color.WHITE)
        add.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#1E40AF"))
        add.setOnClickListener {
            val n = name.text.toString().trim(); val p = pass.text.toString()
            when {
                !Managers.validName(n) -> Toast.makeText(this, "שם לא תקין (בלי . # $ [ ] /)", Toast.LENGTH_LONG).show()
                p.length < 6 -> Toast.makeText(this, "סיסמה קצרה מדי", Toast.LENGTH_LONG).show()
                p != pass2.text.toString() -> Toast.makeText(this, "הסיסמאות לא זהות", Toast.LENGTH_LONG).show()
                else -> {
                    add.isEnabled = false
                    Thread {
                        val ex = Managers.exists(n)
                        val ok = ex == false && Managers.add(n, p)
                        runOnUiThread {
                            add.isEnabled = true
                            Toast.makeText(this, if (ok) "המשתמש $n נוצר" else if (ex == true) "כבר יש משתמש בשם הזה" else "לא נשמר, בדוק חיבור", Toast.LENGTH_LONG).show()
                            if (ok && tab == 6) showUsers()
                        }
                    }.start()
                }
            }
        }
        form.addView(add)
        content.addView(form)
        val listBox = LinearLayout(this); listBox.orientation = LinearLayout.VERTICAL
        content.addView(listBox)
        progress.visibility = View.VISIBLE
        Thread {
            val users = Managers.list()
            runOnUiThread {
                progress.visibility = View.GONE
                if (tab != 6) return@runOnUiThread
                listBox.addView(label("משתמשים קיימים (${users.size})"))
                if (users.isEmpty()) { val tv = TextView(this); tv.text = "עוד אין משתמשים."; tv.setTextColor(Color.parseColor("#55606C")); listBox.addView(tv) }
                for ((u, at) in users) {
                    val row = LinearLayout(this); row.orientation = LinearLayout.HORIZONTAL; row.gravity = Gravity.CENTER_VERTICAL
                    row.setBackgroundResource(R.drawable.card_bg); row.setPadding(dp(14), dp(10), dp(14), dp(10))
                    val rlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    rlp.bottomMargin = dp(6); row.layoutParams = rlp
                    val tv = TextView(this); tv.text = u + (if (at > 0) "  ·  נוצר " + hm(at) else "")
                    tv.textSize = 14.5f; tv.setTextColor(Color.parseColor("#2A2F36"))
                    tv.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    row.addView(tv)
                    row.addView(chip("הסר", "#B00020") {
                        AlertDialog.Builder(this).setTitle("להסיר את $u?")
                            .setMessage("הטלפון שלו יתנתק מחשבון המנהל בפתיחה הבאה של האפליקציה.")
                            .setPositiveButton("הסר") { _, _ -> Thread { Managers.remove(u); runOnUiThread { if (tab == 6) showUsers() } }.start() }
                            .setNegativeButton("ביטול", null).show()
                    })
                    listBox.addView(row)
                }
            }
        }.start()
    }

    // ---------------- Expenses tab ----------------

    private var expPhoto: ByteArray? = null
    private var expPhotoUri: Uri? = null
    private var expPhotoView: TextView? = null

    private val takePhoto = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = expPhotoUri
        if (ok && u != null) loadExpensePhoto(u)
    }
    private val pickPhoto = registerForActivityResult(ActivityResultContracts.GetContent()) { u ->
        if (u != null) loadExpensePhoto(u)
    }

    private fun loadExpensePhoto(u: Uri) {
        progress.visibility = View.VISIBLE
        Thread {
            val bytes = Expenses.preparePhoto(this, u)
            runOnUiThread {
                progress.visibility = View.GONE
                if (bytes == null) { Toast.makeText(this, "לא הצלחתי לקרוא את התמונה, נסה שוב", Toast.LENGTH_LONG).show(); return@runOnUiThread }
                expPhoto = bytes
                expPhotoView?.text = "✓ צילום מצורף (${bytes.size / 1024} KB)"
                expPhotoView?.setTextColor(Color.parseColor("#2E7D32"))
            }
        }.start()
    }

    private fun startCamera() {
        try {
            val dir = File(cacheDir, "photos"); dir.mkdirs()
            dir.listFiles()?.forEach { it.delete() }
            val f = File(dir, "receipt_${System.currentTimeMillis()}.jpg")
            val u = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
            expPhotoUri = u
            takePhoto.launch(u)
        } catch (_: Exception) {
            Toast.makeText(this, "לא נמצאה מצלמה, אפשר לבחור תמונה מהגלריה", Toast.LENGTH_LONG).show()
        }
    }

    private fun label(text: String): TextView {
        val tv = TextView(this); tv.text = text; tv.textSize = 13.5f; tv.setTypeface(null, Typeface.BOLD)
        tv.setTextColor(Color.parseColor("#0D3B66")); tv.setPadding(0, dp(12), 0, dp(4))
        return tv
    }

    private fun field(hint: String, type: Int, value: String = ""): EditText {
        val e = EditText(this); e.hint = hint; e.inputType = type; e.setText(value); e.textSize = 16f
        e.setBackgroundResource(R.drawable.card_bg); e.setPadding(dp(12), dp(10), dp(12), dp(10))
        return e
    }

    private fun showExpenseForm() {
        val tech = Prefs.tech(this) ?: return
        content.removeAllViews()
        if (tech == Const.MANAGER) showExpenseReport()
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL; card.setBackgroundResource(R.drawable.card_bg)
        card.setPadding(dp(16), dp(10), dp(16), dp(16))
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(12); card.layoutParams = lp

        card.addView(label("שם מלא"))
        val name = TextView(this); name.text = tech; name.textSize = 16f
        name.setTextColor(Color.parseColor("#2A2F36")); name.setPadding(dp(4), 0, dp(4), 0)
        card.addView(name)

        card.addView(label("מס' רכב"))
        val vehicle = field("למשל 12-345-67", InputType.TYPE_CLASS_TEXT, Prefs.vehicle(this))
        card.addView(vehicle)

        card.addView(label("סכום (₪)"))
        val amount = field("0", InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        card.addView(amount)

        card.addView(label("סיבה"))
        val reason = field("למשל דלק, חניה, חלק", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        card.addView(reason)

        card.addView(label("צילום החשבונית"))
        val pv = TextView(this)
        pv.text = if (expPhoto != null) "✓ צילום מצורף" else "עוד לא צורף צילום"
        pv.textSize = 14f; pv.setTextColor(Color.parseColor(if (expPhoto != null) "#2E7D32" else "#78808C"))
        expPhotoView = pv
        card.addView(pv)
        val prow = LinearLayout(this); prow.orientation = LinearLayout.HORIZONTAL; prow.setPadding(0, dp(8), 0, 0)
        val cam = chip("📷 צלם", "#1565C0") { startCamera() }
        val gal = chip("🖼️ מהגלריה", "#607D8B") { try { pickPhoto.launch("image/*") } catch (_: Exception) {} }
        for (c in listOf(cam, gal)) {
            val cl = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f); cl.marginEnd = dp(6)
            c.layoutParams = cl; prow.addView(c)
        }
        card.addView(prow)

        val send = Button(this)
        send.text = "📤 שלח טופס"; send.setTextColor(Color.WHITE)
        send.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#2E7D32"))
        val sl = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); sl.topMargin = dp(16)
        send.layoutParams = sl
        send.setOnClickListener {
            val v = vehicle.text.toString().trim()
            val a = amount.text.toString().trim().replace(",", ".").toDoubleOrNull()
            val r = reason.text.toString().trim()
            val missing = when {
                v.isEmpty() -> "חסר מספר רכב"
                a == null || a <= 0 -> "חסר סכום"
                r.isEmpty() -> "חסרה סיבה"
                expPhoto == null -> "חסר צילום של החשבונית"
                else -> null
            }
            if (missing != null) { Toast.makeText(this, missing, Toast.LENGTH_LONG).show(); return@setOnClickListener }
            send.isEnabled = false; send.text = "שולח…"
            Prefs.setVehicle(this, v)
            val photo = expPhoto
            Thread {
                val ok = Expenses.submit(tech, v, a!!, r, photo)
                runOnUiThread {
                    if (ok) {
                        expPhoto = null
                        Toast.makeText(this, "הטופס נשלח ✓", Toast.LENGTH_LONG).show()
                        if (tab == 5) showExpenseForm()
                    } else {
                        send.isEnabled = true; send.text = "📤 שלח טופס"
                        Toast.makeText(this, "השליחה נכשלה, בדוק אינטרנט ונסה שוב", Toast.LENGTH_LONG).show()
                    }
                }
            }.start()
        }
        card.addView(send)
        content.addView(card)

        // what I sent this month
        val month = Expenses.monthKey(System.currentTimeMillis())
        val head = TextView(this)
        head.text = "מה ששלחתי החודש (${Expenses.monthLabel(month)})"
        head.textSize = 15f; head.setTypeface(null, Typeface.BOLD); head.setTextColor(Color.parseColor("#0D3B66"))
        head.setPadding(dp(4), dp(6), dp(4), dp(6))
        content.addView(head)
        val list = LinearLayout(this); list.orientation = LinearLayout.VERTICAL
        content.addView(list)
        Thread {
            val items = Expenses.list(tech, month).reversed()
            runOnUiThread {
                if (tab != 5) return@runOnUiThread
                if (items.isEmpty()) {
                    val tv = TextView(this); tv.text = "עוד לא נשלחו טפסים החודש."; tv.textSize = 14f
                    tv.setTextColor(Color.parseColor("#78808C")); tv.setPadding(dp(4), 0, dp(4), 0); list.addView(tv)
                    return@runOnUiThread
                }
                val total = items.sumOf { it.o.optDouble("amount", 0.0) }
                val tv = TextView(this); tv.text = "${items.size} טפסים · סה״כ ${Expenses.formatAmount(total)}"
                tv.textSize = 13f; tv.setTextColor(Color.parseColor("#78808C")); tv.setPadding(dp(4), 0, dp(4), dp(8))
                list.addView(tv)
                for (x in items) list.addView(expenseCard(tech, x))
            }
        }.start()
    }

    private fun expenseCard(tech: String, item: Expenses.Item): View {
        val e = item.o
        val card = LinearLayout(this)
        card.orientation = LinearLayout.HORIZONTAL; card.gravity = Gravity.CENTER_VERTICAL
        card.setBackgroundResource(R.drawable.card_bg); card.setPadding(dp(14), dp(10), dp(14), dp(10))
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(8); card.layoutParams = lp
        val tv = TextView(this)
        tv.text = "${Expenses.formatAmount(e.optDouble("amount", 0.0))} · ${e.optString("reason", "")}\n" +
            hm(e.optLong("ts", 0L)) + (if (e.optBoolean("photo", false)) " · 📷" else "")
        tv.textSize = 14f; tv.setTextColor(Color.parseColor("#2A2F36"))
        tv.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        card.addView(tv)
        val del = chip("🗑", "#B23A3A") {
            AlertDialog.Builder(this).setTitle("למחוק את הטופס?")
                .setMessage("${Expenses.formatAmount(e.optDouble("amount", 0.0))} · ${e.optString("reason", "")}")
                .setPositiveButton("מחק") { _, _ ->
                    Thread {
                        val ok = Expenses.delete(tech, item.id)
                        runOnUiThread {
                            Toast.makeText(this, if (ok) "נמחק" else "המחיקה נכשלה", Toast.LENGTH_SHORT).show()
                            if (tab == 5) showExpenseForm()
                        }
                    }.start()
                }
                .setNegativeButton("ביטול", null).show()
        }
        card.addView(del)
        return card
    }

    private fun showExpenseReport() {
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL; card.setBackgroundResource(R.drawable.card_bg)
        card.setPadding(dp(16), dp(14), dp(16), dp(16))
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(12); card.layoutParams = lp
        val t = TextView(this)
        t.text = "קובץ אקסל חודשי: גיליון לכל טכנאי, שורה לכל חשבונית עם הצילום."
        t.textSize = 14f; t.setTextColor(Color.parseColor("#2A2F36"))
        card.addView(t)
        card.addView(label("חודש"))
        val months = Expenses.lastMonths()
        val spinner = android.widget.Spinner(this)
        spinner.adapter = android.widget.ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            months.map { Expenses.monthLabel(it) })
        card.addView(spinner)
        val status = TextView(this); status.textSize = 13f; status.setTextColor(Color.parseColor("#78808C"))
        status.setPadding(0, dp(8), 0, 0)
        val btn = Button(this)
        btn.text = "📊 הפק אקסל ושתף"; btn.setTextColor(Color.WHITE)
        btn.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#1E40AF"))
        val bl = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); bl.topMargin = dp(14)
        btn.layoutParams = bl
        btn.setOnClickListener {
            val month = months[spinner.selectedItemPosition.coerceIn(0, months.size - 1)]
            btn.isEnabled = false; status.text = "מכין את הקובץ…"
            Thread {
                val res = Expenses.buildReport(this, month) { s -> runOnUiThread { status.text = s } }
                runOnUiThread {
                    btn.isEnabled = true
                    if (res == null) { status.text = "לא הצלחתי להכין את הקובץ, נסה שוב"; return@runOnUiThread }
                    val (file, count) = res
                    status.text = "$count טפסים ב-${Expenses.monthLabel(month)}"
                    try {
                        val u = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
                        val i = Intent(Intent.ACTION_SEND)
                            .setType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                            .putExtra(Intent.EXTRA_STREAM, u)
                            .putExtra(Intent.EXTRA_SUBJECT, "הוצאות טכנאים ${Expenses.monthLabel(month)}")
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        startActivity(Intent.createChooser(i, "שליחת האקסל"))
                    } catch (_: Exception) { status.text = "הקובץ מוכן אבל לא נמצאה אפליקציה לשיתוף" }
                }
            }.start()
        }
        card.addView(btn)
        card.addView(status)
        content.addView(card)
    }

    // ---------------- Updates tab ----------------

    private fun showUpdates() {
        content.removeAllViews()
        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL; card.setBackgroundResource(R.drawable.card_bg)
        card.setPadding(dp(16), dp(16), dp(16), dp(16))
        val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        lp.bottomMargin = dp(12); card.layoutParams = lp

        val v = TextView(this)
        v.text = "גרסה מותקנת: ${BuildConfig.VERSION_NAME}"
        v.textSize = 16f; v.setTypeface(null, Typeface.BOLD); v.setTextColor(Color.parseColor("#0D3B66"))
        card.addView(v)

        val latest = TextView(this)
        latest.text = "בודק גרסה אחרונה…"; latest.textSize = 13.5f
        latest.setTextColor(Color.parseColor("#78808C")); latest.setPadding(0, dp(6), 0, 0)
        card.addView(latest)

        val btn = Button(this)
        btn.text = "⬇️ בדוק עדכון עכשיו"; btn.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#1E40AF"))
        btn.setTextColor(Color.WHITE)
        val blp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); blp.topMargin = dp(14)
        btn.layoutParams = blp
        btn.setOnClickListener { Updater.check(this, true) }
        card.addView(btn)
        content.addView(card)

        // reset card
        val rcard = LinearLayout(this)
        rcard.orientation = LinearLayout.VERTICAL; rcard.setBackgroundResource(R.drawable.card_bg)
        rcard.setPadding(dp(16), dp(16), dp(16), dp(16))
        val rlp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        rcard.layoutParams = rlp

        val rt = TextView(this)
        val mgrHere = Prefs.tech(this) == Const.MANAGER
        rt.text = if (mgrHere) "התנתקות" else "שינוי טכנאי"; rt.textSize = 15f; rt.setTypeface(null, Typeface.BOLD); rt.setTextColor(Color.parseColor("#0D3B66"))
        rcard.addView(rt)
        val rsub = TextView(this)
        rsub.text = if (mgrHere) "מחובר כעת כמנהל: ${Prefs.mgrUser(this) ?: Managers.ADMIN}"
            else "מחובר כעת: ${Prefs.tech(this)}\nאיפוס דורש קוד הרשאה."
        rsub.textSize = 13f; rsub.setTextColor(Color.parseColor("#78808C")); rsub.setPadding(0, dp(6), 0, 0)
        rcard.addView(rsub)
        val rbtn = Button(this)
        rbtn.text = if (mgrHere) "🚪 התנתק" else "🔓 אפס בחירת טכנאי"; rbtn.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#B00020"))
        rbtn.setTextColor(Color.WHITE)
        val rblp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); rblp.topMargin = dp(12)
        rbtn.layoutParams = rblp
        rbtn.setOnClickListener {
            if (mgrHere) { Prefs.clearTech(this); startActivity(Intent(this, SelectActivity::class.java)); finish() }
            else askResetCode()
        }
        rcard.addView(rbtn)
        content.addView(rcard)

        // fetch latest version info
        Thread {
            var txt = "לא ניתן לבדוק גרסה כרגע"
            try {
                client.newCall(Request.Builder().url("${Const.DB}/appversion.json").build()).execute().use { r ->
                    val b = r.body?.string()
                    if (r.isSuccessful && !b.isNullOrBlank() && b != "null") {
                        val o = JSONObject(b)
                        val code = o.optInt("versionCode", 0); val name = o.optString("versionName", "")
                        txt = if (code > BuildConfig.VERSION_CODE) "🔵 עדכון זמין: $name — לחץ בדוק עדכון"
                        else "✓ האפליקציה מעודכנת (אחרונה: $name)"
                    }
                }
            } catch (_: Exception) {}
            runOnUiThread { if (tab == 2) latest.text = txt }
        }.start()
    }

    private fun askResetCode() {
        val input = EditText(this)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        input.hint = "קוד הרשאה"
        val pad = dp(20)
        val wrap = LinearLayout(this); wrap.setPadding(pad, dp(8), pad, 0); wrap.addView(input)
        AlertDialog.Builder(this)
            .setTitle("איפוס בחירת טכנאי")
            .setMessage("הזן/י קוד הרשאה כדי לאפשר שינוי טכנאי:")
            .setView(wrap)
            .setPositiveButton("אשר") { _, _ ->
                if (input.text.toString().trim() == Prefs.RESET_CODE) {
                    Prefs.clearTech(this)
                    startActivity(Intent(this, SelectActivity::class.java))
                    finish()
                } else {
                    Toast.makeText(this, "קוד שגוי", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("ביטול", null)
            .show()
    }
}
