package com.codone.genta

// Pure Kotlin (no Android classes) so it can be unit tested on a normal JVM.

enum class Kind { NETWORK, AUTH, QUOTA, MODEL, FORMAT, BLOCKED, OTHER }
enum class Choice { YES, NO, TIMEOUT }
class AiException(val kind: Kind, message: String) : RuntimeException(message)

class Action(val kind: String, val id: Int, val text: String, val risky: Boolean, val thought: String, val notes: String)
class Parsed(val action: Action?, val error: String?)

// Strict schema for every AI reply. Anything outside it is rejected, never guessed.
object Schema {
    private val needsId = setOf("click", "type", "enter")
    private val usesText = setOf("open", "type", "ask", "done")
    private val kinds = needsId + setOf("open", "ask", "done", "scroll_down", "scroll_up", "back", "home", "wait")

    private fun sanitize(s: String) = Safety.clean(s).filter { !it.isISOControl() || it == '\n' }.trim()

    fun validate(m: Map<String, Any?>): Parsed {
        fun fail(why: String) = Parsed(null, why)
        val kind = m["action"] as? String ?: return fail("action must be a string")
        if (kind !in kinds) return fail("unknown action \"${kind.take(30)}\"")
        val id = when (val v = m["id"]) {
            null -> -1
            is Int -> if (v in 0..999) v else -1
            is Long -> if (v in 0..999) v.toInt() else -1
            is Double -> if (v == Math.floor(v) && v in 0.0..999.0) v.toInt() else return fail("id must be a whole number")
            else -> return fail("id must be a number")
        }
        if (kind in needsId && id !in 0..999) return fail("$kind needs a valid id")
        val rawText = when (val v = m["text"]) { null -> ""; is String -> v; else -> return fail("text must be a string") }
        val cleanText = sanitize(rawText)
        if (cleanText.length > 500) return fail("text is too long")
        val text = if (kind in usesText) cleanText else ""
        if ((kind == "open" || kind == "type") && text.isEmpty()) return fail("$kind needs text")
        if (kind == "open" && text.length > 60) return fail("app name is too long")
        val risky = when (val v = m["risky"]) { null -> false; is Boolean -> v; else -> return fail("risky must be true or false") }
        val thought = sanitize(m["thought"] as? String ?: "").take(300)
        val notes = sanitize(m["notes"] as? String ?: "").take(500)
        return Parsed(Action(kind, id, text, risky, thought, notes), null)
    }
}

object RetryPolicy {
    const val MAX_ATTEMPTS = 4
    const val MAX_RATE_LIMIT_ATTEMPTS = 5
    fun maxAttempts(rateLimited: Boolean) = if (rateLimited) MAX_RATE_LIMIT_ATTEMPTS else MAX_ATTEMPTS
    fun retryable(code: Int) = code == 429 || code in 500..599
    // 2s, 4s, 8s... (5s, 10s, 20s... for rate limits), capped at 60s, never shorter than what the server asked for.
    fun delayMs(attempt: Int, retryAfterSeconds: Int? = null, rateLimited: Boolean = false): Long {
        val base = if (rateLimited) 5000L else 2000L
        val backoff = base shl attempt.coerceIn(0, 5)
        val server = (retryAfterSeconds ?: 0).coerceIn(0, 60) * 1000L
        return maxOf(backoff, server).coerceAtMost(60000L)
    }
    private val retryDelay = Regex("\"retryDelay\"\\s*:\\s*\"(\\d+)(?:\\.(\\d+))?s\"")
    fun retryDelayFromBody(body: String): Int? {
        val m = retryDelay.find(body) ?: return null
        val whole = m.groupValues[1].toIntOrNull() ?: return null
        return if (m.groupValues[2].any { it != '0' }) whole.coerceAtMost(Int.MAX_VALUE - 1) + 1 else whole
    }
}

enum class TaskState {
    IDLE, PLANNING, EXECUTING, WAITING_FOR_USER, PAUSED, VERIFYING, RECOVERING, COMPLETED, FAILED, CANCELLED;
    val terminal: Boolean get() = this == COMPLETED || this == FAILED || this == CANCELLED
}

// Every task move goes through here. Invalid moves are refused, and nothing leaves CANCELLED.
class TaskMachine {
    @Volatile var state = TaskState.IDLE; private set
    @Volatile var epoch = 0; private set // changes on every pause and resume
    private var resumeTo = TaskState.IDLE
    private val next = mapOf(
        TaskState.IDLE to setOf(TaskState.PLANNING),
        TaskState.PLANNING to setOf(TaskState.EXECUTING, TaskState.WAITING_FOR_USER, TaskState.RECOVERING, TaskState.COMPLETED, TaskState.FAILED),
        TaskState.EXECUTING to setOf(TaskState.VERIFYING, TaskState.PLANNING, TaskState.WAITING_FOR_USER, TaskState.RECOVERING, TaskState.COMPLETED, TaskState.FAILED),
        TaskState.VERIFYING to setOf(TaskState.PLANNING, TaskState.RECOVERING, TaskState.COMPLETED, TaskState.FAILED),
        TaskState.RECOVERING to setOf(TaskState.PLANNING, TaskState.EXECUTING, TaskState.FAILED),
        TaskState.WAITING_FOR_USER to setOf(TaskState.PLANNING, TaskState.EXECUTING, TaskState.COMPLETED, TaskState.FAILED))

    @Synchronized fun go(to: TaskState): Boolean {
        if (to == TaskState.CANCELLED) return cancel()
        if (to == TaskState.PAUSED) return pause()
        val from = state
        if (from.terminal || from == TaskState.PAUSED) return false
        if (to == from) return true
        if (to !in next.getValue(from)) return false
        state = to
        return true
    }

    @Synchronized fun pause(): Boolean {
        val from = state
        if (from.terminal || from == TaskState.PAUSED || from == TaskState.IDLE) return false
        resumeTo = from; state = TaskState.PAUSED; epoch++
        return true
    }

    @Synchronized fun resume(): Boolean {
        if (state != TaskState.PAUSED) return false
        state = resumeTo; epoch++
        return true
    }

    @Synchronized fun cancel(): Boolean {
        if (state.terminal) return false
        state = TaskState.CANCELLED
        return true
    }
}

// Real timings measured while a task runs.
class Metrics {
    private val data = linkedMapOf<String, MutableList<Long>>()
    fun add(name: String, ms: Long) { data.getOrPut(name) { mutableListOf() }.add(ms) }
    fun average(name: String): Long = data[name]?.takeIf { it.isNotEmpty() }?.let { it.sum() / it.size } ?: 0L
    fun max(name: String): Long = data[name]?.maxOrNull() ?: 0L
    fun summary(): String = data.keys.joinToString(" · ", prefix = if (data.isEmpty()) "" else "⏱ ") { "$it avg ${average(it)}ms max ${max(it)}ms (${data[it]!!.size})" }
}
