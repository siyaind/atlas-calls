package com.atlascalls.app

import org.junit.Assert.*
import org.junit.Test

class SwapIdentityTest {
    @Test fun explicitMintWinsOverLabels() {
        val token = Asset("solana", "SOL", "Solana", "solana", usdcSol, type = "token")
        assertEquals(usdcSol, initialSwapMint(token))
        assertEquals(nativeSol, initialSwapMint(token.copy(address = nativeSol, id = "usd-coin")))
        assertEquals("", initialSwapMint(token.copy(network = "eth")))
        assertEquals("", initialSwapMint(token.copy(address = "")))
        assertEquals("", initialSwapMint(token.copy(address = "invalid")))
        assertEquals(nativeSol, initialSwapMint(Asset("solana", "SOL", "Solana")))
        assertEquals(usdcSol, initialSwapMint(Asset("usd-coin", "USDC", "USD Coin")))
    }

    @Test fun transactionIdPreservesLeadingZeroBytes() {
        val tx = ByteArray(70)
        tx[0] = 1
        tx[64] = 58
        assertEquals("1".repeat(63) + "21", swapSignature(tx))
        tx[64] = 0
        assertTrue(runCatching { swapSignature(tx) }.isFailure)
        tx[0] = 2
        assertTrue(runCatching { swapSignature(tx) }.isFailure)
    }
}
