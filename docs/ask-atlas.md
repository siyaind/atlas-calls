# Ask Atlas and market screens

Tap the floating **Ask** button above the navigation tabs. On a token’s analysis page, questions use that asset unless you specify another token. Compare with BTC adds Bitcoin alongside the open asset. Tap a result to open its analysis. Questions are read-only. No order, swap, wallet connection or alert is created.

Today has a **Megafilter** shortcut beside Track wallet. Markets has a Megafilter row with direct links to Coins and Pools. Search still supports names, tickers and contracts.

## Example searches

| Search | What Atlas checks |
| --- | --- |
| buy SOL support and resistence | Solana’s potential support and resistance over the last seven days |
| BTC support 30d | Repeated lows below Bitcoin’s current price over 30 days |
| Which AI coins above $10 million market cap trade the most? | AI category ranked by 24-hour volume |
| coins cap 1m to 50m volume above 1m up 5% | Market cap range, minimum volume and 24-hour gain |
| Base pools volume above 100k 100 holders tax under 5% no honeypots | Base pools filtered for minimum volume and holders, maximum buy and sell taxes, and CoinGecko’s honeypot check |
| SOL funding and open interest | Current reported funding, the leading available contract, open interest and its 24-hour change |
| SOL whale activity over $100k | Reported buys and sells above that threshold in the available swap sample |
| My SOL exposure | SOL in USD and as a percentage of this device’s priced portfolio |
| BTC vs ETH 7d | Price performance over seven days, current valuation and 24-hour volume |
| Compare SOL and ETH funding | Price comparison with reported rates for each asset |
| Coins with negative funding and rising open interest | Filter each page using reported funding and 24-hour open interest changes |
| SOL negative funding and rising OI | Whether both conditions are met, with missing data identified |

## Reading the numbers

The token page opens on a seven-day chart. The range controls update the price move, observed high and low, and the potential support and resistance bands. The separate 24-hour market summary always covers the last day. The buttons below the analysis open detailed reports for the same asset.

Funding is shown as reported by the provider. Venue settlement periods can differ. Funding is not annualized. A price comparison ranks percentage moves over the selected period. Funding and open interest remain current observations. Asset screens with derivative conditions filter one ranked page at a time. Missing values cannot pass a condition.

Whale activity counts sampled on-chain swaps over $10,000 by default. Where the provider can only return one pool, its name is shown. A large swap does not identify a trader or establish intent. The figures may cover only part of the requested time window.

Exposure uses the same holdings and wallet sources as Portfolio. It excludes wallets followed only through Track wallet. Incomplete balances are marked partial. Totals and percentages exclude unpriced holdings. An empty portfolio returns an empty state.

## What the results mean

Ask Atlas uses explicit phrase patterns and CoinGecko’s coin catalog. The discovery endpoint is read-only and calls no LLM. The word “buy” provides context only. The parser handles a limited set of questions. Use the editable filters for other combinations. Monetary filters use USD. Bounds are inclusive. K, M and B mean thousand, million and billion.

For levels, the default chart history is seven days. Other supported histories are one day and 30 days. Atlas compares each sampled price to two neighbors on each side. It groups local peaks or troughs within 0.5% and requires two turns at least four samples apart. The nearest intact group on each side is shown. The sample history does not capture every intraperiod high or low. These are historical estimates and cannot predict a reversal.

SOL, BTC and ETH refer to their native assets. Other duplicate tickers may require a selection. Searching by contract remains available separately.

## Data sources

The API uses [Coins Megafilter](https://docs.coingecko.com/reference/coins-megafilter) and [Pools Megafilter](https://docs.coingecko.com/reference/pools-megafilter). Network, category, venue and exchange fields accept provider IDs. Common aliases such as AI and ETH are mapped automatically. Filter changes request a new first page. Pages contain up to 20 results, and rankings can move between requests.

The honeypot filter excludes unknown results and is unavailable for Solana. It cannot establish that a token is safe. A pool row opens the base token’s research page, which may use another pool for its chart.
