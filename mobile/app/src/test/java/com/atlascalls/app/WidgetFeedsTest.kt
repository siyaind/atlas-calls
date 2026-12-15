package com.atlascalls.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.time.Instant

class WidgetFeedsTest{
    @Test fun computedDistanceUsesTargetAndPreservesDirection(){
        assertEquals(0.30,gap(100.3,100.0),0.001)
        assertEquals(-0.8,gap(2480.0,2500.0),0.001)
    }
    @Test fun headlineKeysCollapseWhitespaceAndPunctuation(){
        assertEquals(storyKey("Solana — upgrade!"),storyKey("SOLANA  upgrade"))
        assertNotEquals(storyKey("SOL added"),storyKey("SOL removed"))
    }
    @Test fun walletSwapsRespectPrivacyAndFallback(){
        val trade=JSONObject("""{"from":{"symbol":"SOL","amount":5},"to":{"symbol":"USDC","amount":300}}""")
        assertEquals("SOL → USDC",swapTitle(trade,false))
        assertTrue(swapTitle(trade,true).contains("300"))
        assertEquals("Swap",swapTitle(JSONObject(),false))
    }
    @Test fun springAndWinterEasternReleasesUseDifferentOffsets(){
        val calendar="""
            BEGIN:VEVENT
            DTSTART;TZID=US-Eastern:20261215T083000
            SUMMARY:Consumer Price Index
            END:VEVENT
            BEGIN:VEVENT
            DTSTART;TZID=US-Eastern:20260615T083000
            SUMMARY:Employment Situation
            END:VEVENT
        """.trimIndent()
        assertEquals(listOf("2026-12-15T13:30:00Z","2026-06-15T12:30:00Z"),
            blsSchedule(calendar).map{Instant.ofEpochMilli(it.at).toString()})
    }
    @Test fun fedScheduleRejectsMissingTimesAndUnrelatedMeetings(){
        val feed="""{"events":[{"title":"FOMC Meeting","month":"2026-12","days":"9","time":"2:00 p.m.","type":"FOMC"},
          {"title":"FOMC Minutes","month":"2026-12","days":"9","type":"FOMC"},
          {"title":"Hearing","month":"2026-12","days":"9","time":"2:00 p.m.","type":"Speech"}]}"""
        assertEquals(Instant.parse("2026-12-09T19:00:00Z").toEpochMilli(),fedSchedule(feed).single().at)
    }
    @Test fun newMatchesCompareSnapshotsByIdentityWithoutTreatingFirstScanAsNew(){
        val a=JSONObject().put("asset",Solana.json()).put("price",100).put("volume",100)
        val b=JSONObject(a.toString()).put("pool","b")
        val first=matchRows(listOf(a,a),null,10L)
        assertEquals(0L,first.single().optLong("newAt"))
        val next=matchRows(listOf(a,b),setOf(matchKey(a)),11L)
        assertEquals(listOf(11L,0L),next.map{it.getLong("newAt")})
    }
    @Test fun countdownIsRelativeToLastSuccessfulFetch(){
        val item=feedRow("CPI","BLS").put("event",3600001L)
        assertTrue(eventHint(item,1).startsWith("In 1h 0m"))
        assertTrue(eventHint(item,3600001).startsWith("Due"))
    }
}
