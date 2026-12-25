package com.codone.genta

import org.junit.Assert.*
import org.junit.Test

class CodecTest {
    @Test fun historyRoundTrip() {
        val list = listOf(Entry("open youtube", "Done: ok", 1000L, 12L))
        assertEquals(list, Codec.parseHistory(Codec.encodeHistory(list)))
    }
    @Test fun stepsRoundTrip() {
        val list = listOf(Entry("t", "Done: ok", 1L, 2L, listOf("1. ✓ open \"YouTube\"", "2. ✗ click \"x\"")))
        assertEquals(list, Codec.parseHistory(Codec.encodeHistory(list)))
    }
    @Test fun oldEntriesWithoutStepsStillLoad() {
        val e = Codec.parseHistory("""[{"task":"a","result":"b","at":1,"sec":2}]""").single()
        assertTrue(e.steps.isEmpty())
    }
    @Test fun corruptedHistoryGivesEmptyList() {
        assertTrue(Codec.parseHistory("{not json").isEmpty())
        assertTrue(Codec.parseHistory("").isEmpty())
        assertTrue(Codec.parseHistory("null").isEmpty())
    }
    @Test fun badEntriesAreSkipped() {
        val raw = """[{"task":"a","result":"b","at":1,"sec":2}, 5, "x", {"foo":1}]"""
        assertEquals(1, Codec.parseHistory(raw).size)
    }
    @Test fun jsonNullEntriesAreSkipped() {
        assertTrue(Codec.parseHistory("""[{"task":null,"result":"b"},{"task":"a","result":null}]""").isEmpty())
        assertTrue(Codec.parseHistory("""[{"task":"a","result":"b","steps":[null,"x"]}]""").single().steps == listOf("x"))
    }
    @Test fun replyInsideFencesOrWords() {
        assertEquals("click", Codec.parseReply("```json\n{\"action\":\"click\"}\n```")!!.getString("action"))
        assertEquals("wait", Codec.parseReply("Sure! {\"action\":\"wait\"} done")!!.getString("action"))
        assertEquals("home", Codec.parseReply("[{\"action\":\"home\"}]")!!.getString("action"))
        assertNull(Codec.parseReply("no json here")); assertNull(Codec.parseReply("{broken"))
    }
    @Test fun replyWithExtraBracketsOrBraces() {
        assertEquals("click", Codec.parseReply("Note [1]: {\"action\":\"click\",\"id\":1}")!!.getString("action"))
        assertEquals("click", Codec.parseReply("{\"action\":\"click\",\"id\":1} {info}")!!.getString("action"))
        assertEquals("a } b", Codec.parseReply("{\"action\":\"type\",\"id\":1,\"text\":\"a } b\"}")!!.getString("text"))
        assertEquals("wait", Codec.parseReply("{bad {\"action\":\"wait\"}")!!.getString("action"))
        assertEquals("wait", Codec.parseReply("prefix {not json} {\"action\":\"wait\"}")!!.getString("action"))
    }
    @Test fun listRoundTripAndCorruption() {
        assertEquals(listOf("a", "b"), Codec.parseList(Codec.encodeList(listOf("a", "b"))))
        assertTrue(Codec.parseList("][").isEmpty())
        assertEquals(listOf("a"), Codec.parseList("""["a", 3, "", null]"""))
    }
}
