package com.codone.genta

import org.junit.Assert.*
import org.junit.Test

class RulesTest {
    private fun ok(vararg p: Pair<String, Any?>) = Schema.validate(mapOf(*p))

    @Test fun validClick() {
        val a = ok("action" to "click", "id" to 3, "thought" to "tap it", "risky" to false).action!!
        assertEquals("click", a.kind); assertEquals(3, a.id)
    }
    @Test fun wholeDoubleIdIsAccepted() = assertEquals(4, ok("action" to "click", "id" to 4.0).action!!.id)
    @Test fun fractionalIdIsRejected() = assertNull(ok("action" to "click", "id" to 4.5).action)
    @Test fun clickNeedsId() = assertNull(ok("action" to "click").action)
    @Test fun idOutOfRange() = assertNull(ok("action" to "click", "id" to 5000).action)
    @Test fun unknownAction() = assertNull(ok("action" to "format_phone").action)
    @Test fun actionMustBeString() = assertNull(ok("action" to 5).action)
    @Test fun typeNeedsText() = assertNull(ok("action" to "type", "id" to 1).action)
    @Test fun openNeedsShortText() {
        assertNull(ok("action" to "open").action)
        assertNull(ok("action" to "open", "text" to "x".repeat(61)).action)
        assertNotNull(ok("action" to "open", "text" to "YouTube").action)
    }
    @Test fun wrongTypesAreRejected() {
        assertNull(ok("action" to "done", "text" to 5).action)
        assertNull(ok("action" to "done", "risky" to "yes").action)
    }
    @Test fun longTextIsRejected() = assertNull(ok("action" to "type", "id" to 1, "text" to "a".repeat(501)).action)
    @Test fun controlCharactersAreRemoved() = assertEquals("hi", ok("action" to "type", "id" to 1, "text" to "h\u0000i\u0007").action!!.text)
    @Test fun scrollNeedsNoId() = assertNotNull(ok("action" to "scroll_down").action)
    @Test fun nonNumericIdIsRejectedEvenForScroll() = assertNull(ok("action" to "scroll_down", "id" to "abc").action)

    @Test fun retryableCodes() {
        assertTrue(RetryPolicy.retryable(429)); assertTrue(RetryPolicy.retryable(503)); assertTrue(RetryPolicy.retryable(500))
        assertFalse(RetryPolicy.retryable(400)); assertFalse(RetryPolicy.retryable(403)); assertFalse(RetryPolicy.retryable(404))
    }
    @Test fun backoffGrowsAndIsCapped() {
        assertEquals(2000L, RetryPolicy.delayMs(0)); assertEquals(4000L, RetryPolicy.delayMs(1)); assertEquals(8000L, RetryPolicy.delayMs(2))
        assertEquals(60000L, RetryPolicy.delayMs(30, 999))
    }
    @Test fun intIdRangeIsChecked() = assertNull(ok("action" to "click", "id" to 5000).action)
    @Test fun rateLimitsWaitLonger() {
        assertEquals(5000L, RetryPolicy.delayMs(0, null, true)); assertEquals(20000L, RetryPolicy.delayMs(2, null, true))
        assertEquals(5, RetryPolicy.maxAttempts(true)); assertEquals(4, RetryPolicy.maxAttempts(false))
    }
    @Test fun retryDelayFromGoogleBody() {
        assertEquals(23, RetryPolicy.retryDelayFromBody("""{"error":{"details":[{"retryDelay":"23s"}]}}"""))
        assertEquals(3, RetryPolicy.retryDelayFromBody("""{"error":{"details":[{"retryDelay":"2.9s"}]}}"""))
        assertEquals(2, RetryPolicy.retryDelayFromBody("""{"error":{"details":[{"retryDelay":"2.0s"}]}}"""))
        assertNull(RetryPolicy.retryDelayFromBody("{}"))
    }
    @Test fun unusedTextIsClearedAndThoughtSanitized() {
        val click = ok("action" to "click", "id" to 1, "text" to "Cancel", "thought" to "hi\u200B\u0007").action!!
        assertEquals("", click.text)
        assertEquals("hi", click.thought)
        assertEquals("", ok("action" to "enter", "id" to 1, "text" to "safe").action!!.text)
        val done = ok("action" to "done", "text" to "ok", "notes" to "n\u200B1\u0000").action!!
        assertEquals("ok", done.text)
        assertEquals("n1", done.notes)
    }
    @Test fun invisibleCharactersAreRemovedFromText() = assertEquals("hi", ok("action" to "type", "id" to 1, "text" to "h\u200Bi").action!!.text)
    @Test fun retryAfterIsHonoured() = assertEquals(30000L, RetryPolicy.delayMs(0, 30))
}
