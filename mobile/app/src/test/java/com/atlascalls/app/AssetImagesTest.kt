package com.atlascalls.app

import org.junit.Assert.*
import org.junit.Test

class AssetImagesTest {
    @Test fun acceptsProviderThumbnails() {
        assertTrue(approvedAssetImage("https://coin-images.coingecko.com/coins/images/486/large/Brandmark-Yellow_%281%29.png?1785810558"))
        assertTrue(approvedAssetImage("https://assets.coingecko.com/rwas/images/1/small/example.webp"))
        assertTrue(approvedAssetImage("https://assets.geckoterminal.com/lztstl4hsiurvhwj8dle33qm9r14"))
        assertTrue(approvedAssetImage("https://static.datapi.jup.ag/token-icons/" + "f".repeat(64) + ".webp"))
    }

    @Test fun rejectsExternalHostsAndTraversal() {
        val base = "https://coin-images.coingecko.com/coins/images/1/large/"
        listOf("", "http://assets.geckoterminal.com/lztstl4hsiurvhwj8dle33qm9r14",
            base.replace(".com/", ".com.example.org/") + "fake.png", base + "..",
            base + "%2E%2e", base + "fake%2Flogo.png", base + "avatar.jpg?source=external",
            "https://static.datapi.jup.ag/token-icons/fake.webp").forEach { assertFalse(it, approvedAssetImage(it)) }
    }

    @Test fun neverUsesTickerAloneToResolveLogo() {
        assertNull(Asset("other", "SOL", "Another project").logoUrl())
        assertNull(Asset("solana", "SOL", "Imposter", "solana", "anotherMint", type = "token").logoUrl())
        assertNotNull(Asset("solana", "SOL", "Solana").logoUrl())
        assertNotNull(Asset("", "USDC", "USD Coin", "solana", usdcSol, type = "token").logoUrl())
    }
}
