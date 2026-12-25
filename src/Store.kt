package com.codone.genta

import android.content.Context

// Local-only storage: settings, task history, usage counters and privacy choices.
object Store {
    @Volatile var wipeCount = 0; private set
    private fun prefs(c: Context) = c.getSharedPreferences("genta", Context.MODE_PRIVATE)
    fun str(c: Context, k: String) = prefs(c).getString(k, "") ?: ""
    fun put(c: Context, k: String, v: String) = prefs(c).edit().putString(k, v).apply()

    fun hasConsent(c: Context) = str(c, "consent") == "1"
    fun setConsent(c: Context) = put(c, "consent", "1")

    fun historyEnabled(c: Context) = str(c, "history_off") != "1"
    fun setHistoryEnabled(c: Context, on: Boolean) {
        put(c, "history_off", if (on) "" else "1")
        if (!on) { clearHistory(c); clearRunning(c) }
    }

    private val usageKey = Regex("(req|in|out|err)_(\\d{4}-\\d{2}-\\d{2})")
    fun history(c: Context): List<Entry> = Codec.parseHistory(str(c, "history"))
    @Synchronized fun clearHistory(c: Context) = put(c, "history", "[]")
    @Synchronized private fun addHistory(c: Context, e: Entry) {
        val safe = e.copy(task = Safety.redact(e.task), result = Safety.redact(e.result), steps = e.steps.map { Safety.redact(it) })
        if (historyEnabled(c)) put(c, "history", Codec.encodeHistory((listOf(safe) + history(c)).take(30)))
    }

    fun saved(c: Context): List<String> = Codec.parseList(str(c, "saved"))
    fun addSaved(c: Context, task: String) = put(c, "saved", Codec.encodeList((listOf(task.trim().take(1000)) + saved(c)).distinct().take(20)))
    fun removeSaved(c: Context, task: String) = put(c, "saved", Codec.encodeList(saved(c) - task))

    // A task that was running when the app died is offered again, never resumed on its own.
    @Synchronized fun markRunning(c: Context, task: String) { if (historyEnabled(c)) put(c, "running", Safety.redact(task)) }
    @Synchronized fun clearRunning(c: Context) = put(c, "running", "")
    fun interrupted(c: Context): String? = str(c, "running").ifBlank { null }
    @Synchronized fun finishTask(c: Context, e: Entry, atWipe: Int = wipeCount) {
        if (atWipe != wipeCount) return
        addHistory(c, e); clearRunning(c)
    }

    private fun day(back: Int = 0) = java.time.LocalDate.now().minusDays(back.toLong()).toString()
    @Synchronized fun countRequest(c: Context, promptTokens: Int, outTokens: Int, atWipe: Int = wipeCount) {
        if (atWipe != wipeCount) return
        val p = prefs(c)
        val today = java.time.LocalDate.now()
        val d = today.toString()
        val e = p.edit()
        e.putInt("req_$d", p.getInt("req_$d", 0) + 1)
        e.putInt("in_$d", p.getInt("in_$d", 0) + promptTokens)
        e.putInt("out_$d", p.getInt("out_$d", 0) + outTokens)
        val cutoff = today.minusDays(7).toString()
        p.all.keys.forEach { k ->
            val m = usageKey.matchEntire(k)
            if (m != null && m.groupValues[2] < cutoff) e.remove(k)
        }
        e.apply()
    }
    @Synchronized fun countError(c: Context, atWipe: Int = wipeCount) {
        if (atWipe != wipeCount) return
        val p = prefs(c)
        val k = "err_${day()}"
        p.edit().putInt(k, p.getInt(k, 0) + 1).apply()
    }
    private fun sum(c: Context, key: String, days: Int) = (0 until days).sumOf { prefs(c).getInt("${key}_${day(it)}", 0) }
    fun usageSummary(c: Context) =
        "Today: ${sum(c, "req", 1)} requests, ${sum(c, "in", 1)} tokens in, ${sum(c, "out", 1)} out, ${sum(c, "err", 1)} errors\n" +
        "Last 7 days: ${sum(c, "req", 7)} requests, ${sum(c, "in", 7) + sum(c, "out", 7)} tokens, ${sum(c, "err", 7)} errors"
    @Synchronized fun resetUsage(c: Context) {
        val e = prefs(c).edit()
        prefs(c).all.keys.filter { it.matches(Regex("(req|in|out|err)_.*")) }.forEach { e.remove(it) }
        e.apply()
    }

    @Synchronized fun wipeAll(c: Context) { wipeCount++; prefs(c).edit().clear().apply(); SecureKey.reset() }
}
