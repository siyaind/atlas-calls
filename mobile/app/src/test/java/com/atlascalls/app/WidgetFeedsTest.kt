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
    @Test fun unlockCapsNeverBecomeTimedEvents(){
        val at=Instant.parse("2027-01-01T00:00:00Z").toEpochMilli()
        val raw=JSONObject().put("precision","month").put("at",at).put("symbol","ZK")
            .put("source","ZK Nation").put("amountType","maximum").put("amount",168000000)
            .put("url","https://docs.zknation.io/").put("detail","Day unspecified")
        val month=unlockRow(raw)!!
        assertTrue(month.text("title").contains("up to"))
        assertTrue(month.text("hint").startsWith("Jan 2027"))
        assertEquals("https://docs.zknation.io/",month.text("link"))
        assertFalse(month.has("event"))
        assertFalse(calendarAlertDue(month,at-1,60000))
        assertTrue(calendarVisible(month,at+86400000))
        assertFalse(calendarVisible(month,Instant.parse("2027-02-01T00:00:00Z").toEpochMilli()))
        val day=unlockRow(raw.put("precision","day"))!!
        assertEquals("2027-01-01",day.text("dateOnly"))
        assertTrue(calendarVisible(day,at+86399999))
        assertFalse(calendarVisible(day,at+86400000))
        assertFalse(calendarAlertDue(day,at,60000))
        val exact=raw.put("precision","time").put("amountType","scheduled")
        assertTrue(calendarAlertDue(unlockRow(exact)!!,at-1,60000))
        assertFalse(calendarAlertDue(unlockRow(exact.put("stale",true))!!,at-1,60000))
    }
    @Test fun earningsUseIssuerDayAndEstimatesRemainSilent(){
        val event=JSONObject().put("date","2026-12-17").put("estimated",false)
        val data=JSONObject().put("event",event).put("source","Nike").put("status","scheduled")
        val us=Asset("nike","NKE","Nike",type="rwa")
        val row=earningsRow(us,data)!!
        val midnight=Instant.parse("2026-12-17T05:00:00Z").toEpochMilli()
        assertFalse(calendarAlertDue(row,midnight-1,3600000))
        assertTrue(calendarAlertDue(row,midnight,3600000))
        assertFalse(calendarVisible(row,midnight+86400000))
        assertFalse(calendarAlertDue(earningsRow(us,data.put("status","estimated"))!!,midnight,3600000))
        event.put("estimated",true)
        assertFalse(calendarAlertDue(earningsRow(us,data.put("status","scheduled"))!!,midnight,3600000))
        event.put("estimated",false)
        val europe=earningsRow(us.copy(id="asml-holding-nv"),data)!!
        assertTrue(calendarAlertDue(europe,midnight-6*3600000L,3600000))
        assertFalse(calendarAlertDue(europe,midnight-6*3600000L-1,3600000))
    }
}
