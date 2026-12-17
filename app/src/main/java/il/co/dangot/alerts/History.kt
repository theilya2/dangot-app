package il.co.dangot.alerts

import android.content.Context
import org.json.JSONObject

/**
 * Keeps a record of every alert a technician received and how he answered.
 * Firebase: /history/<tech>/<id> = {title, text, ts, deliveredAt, ackAt, reply, + case fields}
 * A reply other than "מאשר" is also sent to the manager's phone as a new alert.
 */
object History {
    const val OK = "מאשר"
    const val NO = "לא אגיע היום"
    const val COORD = "צריך תאום"
    private const val KEEP_MS = 30L * 24 * 3600_000L

    /** Optional case fields the work diary may add to an alert. */
    val CASE_FIELDS = arrayOf("caseId", "customer", "product", "address")

    fun delivered(ctx: Context, id: String, n: JSONObject) {
        val tech = Prefs.tech(ctx) ?: return
        if (id.isEmpty()) return
        val o = JSONObject()
            .put("title", n.optString("title", "התראה"))
            .put("text", n.optString("text", ""))
            .put("ts", n.optLong("ts", System.currentTimeMillis()))
            .put("deliveredAt", System.currentTimeMillis())
        for (f in CASE_FIELDS) if (n.optString(f, "").isNotBlank()) o.put(f, n.optString(f))
        Thread { Api.patch(Api.url("history", tech, id), o) }.start()
    }

    /** Records the technician's answer, removes the alert, and tells the manager when it isn't a plain yes. */
    fun reply(ctx: Context, id: String, title: String, text: String, reply: String, done: (() -> Unit)? = null) {
        val tech = Prefs.tech(ctx) ?: return
        if (id.isEmpty()) return
        Prefs.addSeen(ctx, id)
        Reminder.stop(ctx, id)
        val now = System.currentTimeMillis()
        Thread {
            Api.patch(Api.url("history", tech, id),
                JSONObject().put("ackAt", now).put("reply", reply))
            Api.put(Api.url("ack", id),
                JSONObject().put("tech", tech).put("at", now).put("reply", reply).put("title", title))
            Api.delete(Api.url("notify", tech, id))
            if (reply != OK && tech != Const.MANAGER) {
                Api.put(Api.url("notify", Const.MANAGER, "reply_$now"),
                    JSONObject().put("title", "$tech: $reply").put("text", "$title\n$text".trim())
                        .put("ts", now).put("from", tech).put("replyTo", id))
            }
            done?.invoke()
        }.start()
    }

    /** Drops this technician's records older than 30 days. */
    fun prune(ctx: Context) {
        val tech = Prefs.tech(ctx) ?: return
        Thread {
            val all = Api.getObj(Api.url("history", tech)) ?: return@Thread
            val cutoff = System.currentTimeMillis() - KEEP_MS
            val keys = all.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val at = all.optJSONObject(k)?.optLong("deliveredAt", 0L) ?: 0L
                if (at in 1 until cutoff) Api.delete(Api.url("history", tech, k))
            }
        }.start()
    }
}
