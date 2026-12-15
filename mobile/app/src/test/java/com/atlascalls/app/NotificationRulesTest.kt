package com.atlascalls.app
import org.junit.Assert.*
import org.junit.Test
class NotificationRulesTest {
    @Test fun crossesMidnight(){
        assertTrue(quiet(23,22,7))
        assertTrue(quiet(0,22,7))
        assertFalse(quiet(7,22,7))
        assertFalse(quiet(12,10,10))
        assertTrue(quiet(10,10,12))
    }
    @Test fun walletAddressLeadingZeros(){
        assertEquals("1".repeat(32),walletAddress(ByteArray(32)))
        assertEquals("1".repeat(31)+"2",walletAddress(ByteArray(32).also{it[31]=1}))
        assertEquals("So11111111111111111111111111111111111111112",walletAddress("069b8857feab8184fb687f634618c035dac439dc1aeb3b5598a0f00000000001".chunked(2).map{it.toInt(16).toByte()}.toByteArray()))
        assertTrue(runCatching{walletAddress(ByteArray(33))}.isFailure)
    }
}
