# Atlas Calls local verification

This is a historical debug report. See [release verification](submission.md#release-and-submission-checks) for Android 1.8.0 and [Smart Swap](swap.md) for the subsequent fee test.

14 December 2026 • Android API 35 emulator • debug package com.atlascalls.app

| Today | Scan to Know |
| --- | --- |
| ![Market dashboard](images/today.png) | ![Three recognized assets](images/scan-ready.png) |
| **Solana overview** | **Smart Swap** |
| ![Solana price and actions](images/solana.png) | ![Live route comparison](images/swap2.png) |
| **PDF scan** | **Ethereum chart** |
| ![PDF scan results](images/pdf-done.png) | ![Ethereum price](images/chart-updated.png) |
| **Market intelligence** | **Two-route preview** |
| ![Solana intelligence](images/pulse.png) | ![Comparison with two providers](images/swap.png) |

These are captured examples. Market prices and quotes change.

## Results

- All 79 automated Node tests passed. Run `node --test backend/*.test.mjs`. The suite covers signature binding, call outcomes, watchlists, alerts, research, community access, risk calculations, routing, scan noise and fee-account checks.
- All 32 live checks passed with the local server running. Run `node backend/live-check.mjs` to repeat. This uses provider credits. It checks the market and RWA APIs, on-chain USDC, catalog search, scan, daily utilities, issuer comparison, exposure, portfolio risk, yields, derivatives, smart money, historical replay and an unsigned swap preview. The checks confirm responses and selected fields. Additional checks cover the local stream, AI passage selection, personalized feed, whale data, orders, issuer history, wallet history and portfolio risk. The results do not verify every asset or provider observation.
- Gradle assembled the debug APK. Android apksigner verified its v2 signature. A scan of the unpacked APK found none of the four configured server values checked, including the CoinGecko and Jupiter credentials, RPC URL and fee address.
- Installed the build using the local launcher. Verified dashboard data, search, the Solana chart, and a shared-image scan that matched BNB, ZEC and BTC. The Android share flow also recognized BTC, ETH, SOL and XAU from a PDF. The live Ethereum chart, SOL market intelligence view and three-way route comparison were checked on the emulator. A previous version matched unrelated labels and two-letter icon text. Scans are still subject to OCR and ticker ambiguity.
- The Solana Mobile Fake Wallet app signed an authentication message and a one-hour SOL paper call. The backend accepted the signed record. Historical replay passed. The newly signed call had yet to reach its one-hour deadline at test time.
- Jupiter and Raydium returned live prices in both directions for SOL and USDC. A 10 USDC preview showed an included 0.01 USDC fee. A separate live quote check returned two providers and a 50/50 split for SOL/USDC. The bridge preview returned USDC quotes for Base, Ethereum and Arbitrum. No real swap, transfer, funding or token-account creation was attempted.
- A live SOL tick arrived over CoinGecko WebSocket. NVIDIA showed issuer token quotes, distributions and three return correlations. The liquidation feed connected, but no live liquidation was observed during the test. No speculative prices were populated.
- The installed MiniLM model selected the passage about rising BTC prices from a natural-language query. The reader extracted text from public Bitcoin and Ethereum pages. A Solana documentation request returned HTTP 429. Webpage support depends on site availability.
- The additional exchange connectors were tested using mock credentials and responses. Private accounts have not been contacted. Wallet history backtests use current holdings and historical prices. See [portfolio scope](portfolio.md).

## Remaining validation

The configured fee wallet parsed correctly. The RPC check found no active native SOL account and no usable USDC associated token account at the recipient. A small SOL fee cannot create a rent-exempt account by itself. SPL fee transfers need the matching recipient account. The service keeps those routes in preview and does not add account-creation costs. Recheck accounts before funded testing. The fee recipient is not the user's signing wallet.

The adaptive model has only been tested with controlled fixtures. It defaults to quote comparison until there are enough comparable wallet simulations. No execution-quality claim has been validated. Mainnet transaction execution and fee settlement still require independent review and a funded end-to-end test. The app uses a local development wallet identity and has not been tested on physical Seeker hardware.

External language-model research, Finnhub earnings and private exchange balance sync require separate configuration. Market summaries, optional CSV imports, issuer comparisons and yield exploration are available independently. Scheduled orders require fresh quotes and wallet approval. Cross-chain execution and automatic conversion of all fees to one currency remain unavailable. Yield credits require manual entry and the annual export is a transaction record. Background notification delivery on physical devices and multi-device circle behavior remain unverified.
