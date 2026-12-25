package com.codone.genta

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class Entry(val task: String, val result: String, val at: Long, val seconds: Long, val steps: List<String> = emptyList())

// Reads saved JSON defensively: damaged data gives an empty list, never a crash.
object Codec {
    fun parseHistory(raw: String): List<Entry> = try {
        val a = JSONArray(raw)
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i)
            if (o != null && !o.isNull("task") && !o.isNull("result")) Entry(o.optString("task"), o.optString("result"), o.optLong("at"), o.optLong("sec"), stepsOf(o)) else null
        }
    } catch (e: JSONException) { emptyList() }

    private fun stepsOf(o: JSONObject): List<String> {
        val a = o.optJSONArray("steps") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i -> if (a.isNull(i)) null else a.optString(i, "").takeIf { it.isNotBlank() } }
    }

    fun encodeHistory(list: List<Entry>): String =
        JSONArray(list.map { JSONObject().put("task", it.task).put("result", it.result).put("at", it.at).put("sec", it.seconds).put("steps", JSONArray(it.steps)) }).toString()

    fun parseList(raw: String): List<String> = try {
        val a = JSONArray(raw)
        (0 until a.length()).mapNotNull { i -> (a.opt(i) as? String)?.takeIf { it.isNotBlank() } }
    } catch (e: JSONException) { emptyList() }

    fun encodeList(list: List<String>): String = JSONArray(list).toString()

    fun toMap(o: JSONObject): Map<String, Any?> = o.keys().asSequence().associateWith { k -> o.opt(k).takeIf { it !== JSONObject.NULL } }

    // Finds the first valid JSON object in a model reply, even inside code fences, extra words, brackets, or a one-item array.
    fun parseReply(raw: String): JSONObject? {
        var i = 0
        var tries = 0
        while (i < raw.length && tries++ < 32) {
            val start = raw.indexOf('{', i)
            if (start < 0) return null
            val end = findObjectEnd(raw, start)
            if (end < 0) { i = start + 1; continue }
            try { return JSONObject(raw.substring(start, end + 1)) } catch (e: JSONException) { i = start + 1 }
        }
        return null
    }

    private fun findObjectEnd(s: String, start: Int): Int {
        var depth = 0
        var inString = false
        var escaped = false
        for (idx in start until s.length) {
            val ch = s[idx]
            if (inString) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == '"') inString = false
                continue
            }
            when (ch) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> if (--depth == 0) return idx
            }
        }
        return -1
    }
}
