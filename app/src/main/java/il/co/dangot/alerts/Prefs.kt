package il.co.dangot.alerts

import android.content.Context

object Prefs {
    private fun p(c: Context) = c.getSharedPreferences("dangot", Context.MODE_PRIVATE)

    fun tech(c: Context): String? = p(c).getString("tech", null)
    fun setTech(c: Context, t: String) = p(c).edit().putString("tech", t).apply()
    fun clearTech(c: Context) = p(c).edit().remove("tech").remove("mgrUser").apply()

    /** Which manager user is logged in (only when tech == Const.MANAGER). */
    fun mgrUser(c: Context): String? = p(c).getString("mgrUser", null)
    fun setMgrUser(c: Context, u: String) = p(c).edit().putString("mgrUser", u).apply()
    fun isAdmin(c: Context) = tech(c) == Const.MANAGER && (mgrUser(c) ?: Managers.ADMIN) == Managers.ADMIN

    fun vehicle(c: Context): String = p(c).getString("vehicle", "") ?: ""
    fun setVehicle(c: Context, v: String) = p(c).edit().putString("vehicle", v).apply()

    const val RESET_CODE = "dangot67778"

    fun seen(c: Context): Set<String> = p(c).getStringSet("seen", HashSet()) ?: HashSet()
    fun isSeen(c: Context, id: String): Boolean = seen(c).contains(id)
    fun addSeen(c: Context, id: String) {
        val s = HashSet(seen(c))
        s.add(id)
        // keep only the most recent ~200 ids to avoid unbounded growth
        val trimmed = if (s.size > 200) s.toList().takeLast(200).toHashSet() else s
        p(c).edit().putStringSet("seen", trimmed).apply()
    }
}
