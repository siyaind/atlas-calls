package com.atlascalls.app

// Keep direct CDN retries narrowly scoped. A logo URL can originate in user-saved metadata.
private val coinImage = Regex(
    """https://(?:coin-images|assets)\.coingecko\.com/(?:coins|rwas|assets|tokens)/images/\d+/(?:small|thumb|large|standard)/[^/?#\\\s]+(?:\?\d+)?"""
)
private val poolImage = Regex("""https://assets\.geckoterminal\.com/[A-Za-z0-9_-]{20,90}""")
private val swapImage = Regex("""https://static\.datapi\.jup\.ag/token-icons/[0-9a-f]{64}\.webp""")
private val unsafePath = Regex("""(?:\\|%2f|%5c|%2e|%25|%00|/\.{1,2}(?:\?|$))""", RegexOption.IGNORE_CASE)

internal fun approvedAssetImage(url: String): Boolean =
    url.length in 1..750 && !unsafePath.containsMatchIn(url) &&
        (coinImage.matches(url) || poolImage.matches(url) || swapImage.matches(url))

// Defaults for the two built-in swap options, including first launch with an empty cache.
// Never infer identity from a ticker shared by unrelated mints.
internal const val nativeSol = "So11111111111111111111111111111111111111112"
internal const val usdcSol = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v"
internal fun Asset.logoUrl(): String? {
    if (approvedAssetImage(image)) return image
    val mint = when {
        type == "token" && network == "solana" -> address
        type == "coin" && id == "solana" -> nativeSol
        type == "coin" && id == "usd-coin" -> usdcSol
        else -> return null
    }
    return when (mint) {
        nativeSol -> "https://coin-images.coingecko.com/coins/images/4128/large/solana.png?1718769756"
        usdcSol -> "https://coin-images.coingecko.com/coins/images/6319/large/USDC.png?1769615602"
        else -> null
    }
}
