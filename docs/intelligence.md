# Atlas market intelligence

Open an asset and select Intelligence. The active asset and its contract determine the data source. Switching assets never merges holdings by ticker. A raw coin without a supported contract may only have market and derivatives data. For the native Solana coin, onchain views inspect wrapped SOL. Underlying RWAs require selecting an issuer token for contract research.

## Pulse and personal data

Pulse combines [global crypto sentiment](https://docs.coingecko.com/reference/crypto-global), positive votes from the selected [coin profile](https://docs.coingecko.com/reference/coins-id), and the fraction of reported perpetual contracts with positive funding. All three measure different populations. The fear and greed gauge describes the entire cryptocurrency market, including when the selected asset is an RWA.

Atlas estimates **market stress** using an equal-weight mean of available factors. Each factor contributes its absolute magnitude divided by the saturation threshold, multiplied by 100, capped at 100 and rounded. A score requires at least two observed factors.

| Factor | Saturation | Input |
|---|---:|---|
| 24-hour price move | 15% | Absolute percentage change |
| Peak-to-trough drawdown | 30% | Worst observed decline from a preceding high over up to seven days |
| 24-hour change in open interest | 35% | Absolute percentage change from CoinGecko's underlying endpoint |
| Intraday trading range | 25% | High divided by low minus one, expressed in percentage points |

These are design assumptions. The score does not estimate the probability of loss, liquidation or a contract exploit. Different assets may have different coverage. Onchain drawdown uses traded, completed hourly bars for the leading pool. Thin markets and newly indexed assets may have sparse histories.

Personal context comes from this installation's watchlist and manual positions, plus up to 500 recent records from the signed-in wallet. It displays selected-asset call counts and the correct outcomes among scored decisions. Manual exposure uses the observed USD price and entered units. Neither the call records nor personal holdings are added to the AI context.

## Whales and following

The whale tape displays swaps above the selected dollar threshold. The default is $10,000. One alert per network and token contract can be saved, up to twelve on one installation. Use Remove in the active list to disable an alert. Notification access is optional. WorkManager requests periodic checks at intervals of at least 15 minutes when connected to the local backend. Android may delay background work.

The preferred source is the [all-pool token trades endpoint](https://docs.coingecko.com/reference/token-trades-contract-address). When unavailable, Atlas labels and uses a single leading pool from [CoinGecko](https://docs.coingecko.com/reference/top-pools-contract-address). The fallback can miss swaps in other pools. The tape samples the latest returned page and cannot guarantee full transaction coverage. Orders are classified by the tracked token's position in the observed swap. Routed transactions can involve multiple legs or intermediary programs. Large trades alone do not establish a trader's identity or profitability.

Alert checks ignore anomalous entries, trades older than the rule, transactions older than 24 hours and duplicate hashes within each rule. One notification per rule summarizes new matching transactions with the largest newly observed swap. Follow adds the reported sender to a device-private list. Expand an address under Following for available swaps and PnL. Paid access is required for ranked holders, ranked traders and wallet analysis.

## Perpetual contracts and liquidations

[CoinGecko derivatives](https://docs.coingecko.com/reference/derivatives-tickers) provides perpetual contracts, with a maximum of 250 on this screen. [Aggregates](https://docs.coingecko.com/reference/derivatives-underlyings) take precedence for open interest. Without them Atlas presents a labeled sum over contracts with available values. Rate periods can differ between venues. Atlas does not annualize the values. The server records available underlying OI and funding snapshots in five-minute buckets when users query them, retains 30 days and displays at most 288 observed buckets. Missing intervals stay missing.

The liquidation tab matches a Bybit linear USDT perpetual using CoinGecko's exact underlying identifier, then subscribes to the [Bybit allLiquidation public stream](https://bybit-exchange.github.io/docs/v5/websocket/public/all-liquidation). No private trading credentials are needed. The phone refreshes the observed data every nine seconds. The backend subscribes on demand, retaining up to 10,000 events per active symbol in memory for up to an hour. It closes inactive feeds after roughly 90 to 110 seconds. No pre-subscription event history is inferred.

The map groups observed events by five-minute windows and bankruptcy price bands. Each cell uses the **estimated USDT notional** from reported bankruptcy price multiplied by executed contract size. Bybit reports Buy for a liquidated long and Sell for a liquidated short. Tap a time column to inspect directional sums. Empty periods can reflect no observed events, an interrupted connection or limited coverage. This is one venue's observed activity. It cannot predict prices at which positions elsewhere will liquidate.

## Research

Generate brief summarizes current metrics. Ask Atlas submits a user-entered question with the public observations to the configured OpenAI-compatible chat provider. The backend variables are `AI_BASE_URL`, `AI_MODEL` and optionally `AI_API_KEY`. Avoid personal material in the question. Up to four prior turns may be included for follow-up questions. When the model provider is unavailable, market questions use local facts, semantic retrieval and measured indicators. MiniLM can rank observations for related questions. Generated commentary is unverified. Check the original market fields and linked articles before relying on interpretations.

## Verification

Run `node --test backend/intelligence.test.mjs` locally. Tests cover request scope, missing values, private watchlists, AI input separation, transaction deduplication, time and price bins, and deterministic risk calculations. Live market values are excluded from the fixtures.
