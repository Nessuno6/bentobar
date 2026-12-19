package com.meridian11.books.bentobar.items

import android.content.Context

/**
 * The earbuds' charging cases as last read ([DevicesRules.Case]): Samsung knows a case's level only while an earbud is in
 * it or just out of it, so the last level read is kept, in BentoBar's own preferences, and shown until the next reading.
 * Kept by the earbuds' name, never their address.
 */
object Cases {
    private val prefs by lazy { Env.app.getSharedPreferences("devices", Context.MODE_PRIVATE) }
    @Volatile private var cached: List<DevicesRules.Case>? = null

    fun all(): List<DevicesRules.Case> = cached ?: DevicesRules.decodeCases(prefs.getString(KEY, null)).also { cached = it }

    /** A reading of [name]'s case: kept, unless it says what was kept already a moment ago. Any thread. */
    /** When each case was last seen charging (wall clock), in memory only: it says so only while a bud is in it. */
    private val chargingAt = HashMap<String, Long>()

    /** Whether [name]'s case was charging when last read, a moment ago. */
    @Synchronized fun charging(name: String): Boolean {
        val key = name.trim().lowercase()
        return chargingAt[key]?.let { System.currentTimeMillis() - it < DevicesRules.CASE_FRESH_MS } == true
    }

    @Synchronized fun saw(name: String, level: Int, charging: Boolean = false, seenAt: Long = System.currentTimeMillis()) {
        val clean = name.trim()
        if (clean.isEmpty() || level !in 1..100) return
        val key = clean.lowercase()
        val now = System.currentTimeMillis()
        val at = seenAt.coerceAtMost(now)
        val was = all().firstOrNull { it.name.trim().equals(clean, ignoreCase = true) }
        // Never overwrite a newer local case reading with an older remote snapshot.
        if (was != null && at < was.at - DevicesRules.CASE_FRESH_MS / 2) return
        if (charging) chargingAt[key] = now else chargingAt.remove(key)
        if (was != null && was.level == level && (at <= was.at || at - was.at < DevicesRules.CASE_FRESH_MS / 2)) return
        val next = DevicesRules.remember(all(), clean, level, at)
        cached = next
        prefs.edit().putString(KEY, DevicesRules.encodeCases(next)).apply()
    }

    /** Removes [name]'s saved case from the device, the widget and any watching apps. */
    @Synchronized fun forget(name: String) {
        val clean = name.trim()
        chargingAt.remove(clean.lowercase())
        val next = DevicesRules.forgetCase(all(), clean)
        cached = next
        prefs.edit().putString(KEY, DevicesRules.encodeCases(next)).apply()
        com.meridian11.books.bentobar.widget.WidgetStore.forget(Env.app, "case:$clean")
        if (clean != name) com.meridian11.books.bentobar.widget.WidgetStore.forget(Env.app, "case:$name")
        com.meridian11.books.bentobar.widget.WidgetUpdater.changed()
        Ticker.refresh()
        if (com.meridian11.books.bentobar.data.Sharing.on.value) {
            runCatching { Env.app.contentResolver.notifyChange(DevicesProvider.BASE, null) }
        }
    }

    private const val KEY = "cases"
}
