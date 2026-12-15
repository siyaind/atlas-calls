package com.atlascalls.app

import org.junit.Assert.*
import org.junit.Test

class WalletDeliveryTest {
    @Test fun onlyStandardAndroidSwapsCanUseWalletDelivery(){
        assertTrue(walletSends(true,false,false))
        assertFalse(walletSends(true,true,false))
        assertFalse(walletSends(true,false,true))
        assertFalse(walletSends(false,false,false))
    }
    @Test fun errorsAreSpecificAndDoNotLeakWalletPayloads(){
        assertTrue(walletFailure("Auth token invalid").contains("reconnect"))
        assertTrue(walletFailure("Timed out while waiting for result").contains("timed out"))
        assertTrue(walletFailure("Transaction payloads invalid").contains("rejected"))
        assertTrue(walletFailure("Remote exception",-32601).contains("support"))
        assertFalse(walletFailure("sensitive transaction data").contains("sensitive"))
    }
    @Test fun digestBindsWalletAndAllMessageBytes(){
        val raw=ByteArray(171)
        raw[0]=1;raw[65]=-128;raw[66]=1;raw[69]=1
        val owner="1".repeat(32)
        val id=walletSwapDigest(raw,owner)
        assertEquals(64,id.length)
        raw[170]=7
        assertNotEquals(id,walletSwapDigest(raw,owner))
        raw[70]=1
        assertTrue(runCatching{walletSwapDigest(raw,owner)}.isFailure)
        raw[70]=0;raw[1]=1
        assertTrue(runCatching{walletSwapDigest(raw,owner)}.isFailure)
    }
    @Test fun signatureMustBeExactly64NonzeroBytes(){
        assertTrue(runCatching{returnedSignature(ByteArray(64))}.isFailure)
        assertTrue(runCatching{returnedSignature(ByteArray(63){1})}.isFailure)
        val sig=ByteArray(64);sig[63]=58
        assertEquals("1".repeat(63)+"21",returnedSignature(sig))
    }
}
