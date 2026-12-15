package com.atlascalls.app

import org.junit.Assert.*
import org.junit.Test

class WalletTrackerTest {
    @Test fun pricePresetsKeepSmallTokensAndRoundToCentsForLargePrices(){
        assertEquals("631.33",presetPrice(701.4805022432156,-10))
        assertEquals("0.0000000126",presetPrice(0.000000012,5))
        assertEquals("120000",presetPrice(100000.0,20))
    }
    @Test fun validPublicAddresses(){
        assertTrue(publicAddress("11111111111111111111111111111111"))
        assertTrue(publicAddress("So11111111111111111111111111111111111111112"))
        assertTrue(publicAddress("0x"+"aB".repeat(20)))
    }
    @Test fun rejectsMalformedInput(){
        for(input in listOf("","a".repeat(32),"1".repeat(35),"0x"+"z".repeat(40),"0x1234","Z".repeat(44),"a".repeat(88)))assertFalse(publicAddress(input))
    }
}
