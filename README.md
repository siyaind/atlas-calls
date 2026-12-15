# Atlas Calls

**A daily crypto market companion for Android.** Track public wallets, understand portfolio exposure, research tokens, ask market questions, set alerts and compare Solana swap routes in one app. Atlas helps active traders carry a question from discovery through monitoring and wallet-approved action.

[**Download the Android APK**](https://atlascalls.xyz/Atlas-Calls.apk) · [Website](https://atlascalls.xyz/) · [Watch the demo (2:59)](https://youtu.be/jU1giwmOUmk) · [APK checksum](https://atlascalls.xyz/apk.sha256) · [Judge walkthrough](docs/submission.md)

**Android 1.8.1 · Build 15 · Kotlin and Jetpack Compose · Android 8+**

Version 1.8.1 fixes a crash when switching finance tabs. Version 1.8 adds opt-in Firebase delivery, [token unlock schedules](docs/unlocks.md) and [issuer earnings dates](docs/earnings.md). The calendars cover selected assets. Estimated dates, monthly windows and maximum amounts are labeled separately. Production continues to use private Vercel Blob storage with batched writes for eligible requests.

This is the source version. The APK and checksum links point to the latest published build. Check **Settings** for the installed version.

| Track a wallet | Understand your portfolio | Research a token | Follow from home |
| :---: | :---: | :---: | :---: |
| <img src="docs/screens/wallet-1.8.png" width="205" alt="Public Ethereum wallet with partial balance, available P&L and holdings"> | <img src="docs/screens/portfolio-1.8.png" width="205" alt="Illustrative manual BTC and SOL holdings with allocation and value changes"> | <img src="docs/screens/asset-1.8.png" width="205" alt="Bitcoin chart and tested resistance"> | <img src="docs/screens/widgets-1.8.png" width="205" alt="Bitcoin news and distance to resistance on the Android home screen"> |

Captured on Android 1.8.0. Portfolio quantities are illustrative manual entries. The tracked address is a public example from CoinGecko's documentation and its balance is partial. Prices and headlines are snapshots from 15 December 2026. Market data by [CoinGecko API](https://www.coingecko.com/en/api).

## What traders can do

| Workflow | Features |
| --- | --- |
| Monitor holdings | Public-wallet holdings, recent trades and available P&L. Portfolio allocation, exposure, observed value history and fixed-quantity backtests. |
| Understand an asset | Token charts, support and resistance, holder and risk information, sampled whale swaps, funding and open interest. |
| Ask and discover | A floating Ask Atlas panel for supported market questions, comparisons and exposure. Coins and Pools Megafilter for market and onchain filters. |
| Research on the phone | Camera, screenshot and PDF text recognition on the device. Review and remove private text before sending it for asset matching. |
| Stay informed | Watchlists, asset news, price alerts from token pages, an inbox, quiet hours and opt-in Firebase delivery. |
| Compare markets | Tokenized stocks and other RWAs, issuer comparisons, available reference quotes and selected earnings, unlock and macro calendars. |
| Consider execution | Solana route comparison with the 0.10% Atlas fee included, simulation and explicit wallet approval. Swap reminders and a separate cross-chain quote preview. |
| Review decisions | Signed paper forecasts, benchmark outcomes, historical replay, private source analytics, public caller records and private circles. |
| Track finances | Risk scenarios, available yield data, earnings records, CSV import/export and server-configured read-only exchange connectors. |
| Personalize | System/light/dark appearance, hidden balances, screenshot blocking and installation-data controls. |

Seven resizable home-screen widgets cover **watchlist news, nearby price levels, wallet moves, portfolio value, next events, futures and new screener matches**. Each has its own settings and refresh schedule. Full behavior and limitations are documented in [widgets](docs/android-widgets.md), [Ask Atlas](docs/ask-atlas.md), [portfolio](docs/portfolio.md), [finance](docs/finance.md) and [community](docs/community.md).

## Why Android and Solana Mobile

The native Kotlin app combines Android sharing and on-device OCR with wallet handoff, background checks, phone notifications and home-screen widgets. A trader can open an asset from a widget, inspect its data, set a target and return later through an alert. Mobile Wallet Adapter and Seeker Connect handle wallet authorization and signing.

## Judge quick start

1. Install the APK on Android 8 or later. The release connects to the deployed backend at https://atlascalls.xyz/api. Market browsing requires no wallet or user-supplied API key.
2. Open **Today → Track wallet** to inspect a public address. Use **Portfolio → Set holding** for a manual example, then ask **My portfolio exposure**. Manual quantities contribute to the total.
3. Search for Bitcoin or Solana, open its analysis and try **Ask**, **Set alert**, and **Megafilter**. **Today → Scan → Files** accepts an example screenshot for text recognition.
4. Connect a compatible wallet on the same Android device. The demo uses [Solana Mobile Fake Wallet](https://github.com/solana-mobile/mobile-wallet-adapter/releases) on an isolated emulator. Review the app identity and approve the login message.
5. Open **Calls → New call**, choose an asset, horizon and SOL or USD benchmark, review the terms and sign the separate forecast message. Atlas shows an active record with its entry and review time. This paper decision moves no funds.
6. Use **Historical replay** for an immediate completed example. It stays outside the signed score. A new call needs its full horizon to elapse and reliable closing observations before scoring.

See [wallet testing](docs/android-wallet-test.md) for identity verification and cancellation checks. A physical Seeker is optional for this track. Direct Seeker hardware behavior has not been verified.

## Demo

The completed feature walkthrough is **2 minutes 59 seconds**, with voiceover, real Android recordings and wallet connection/signing. It combines 1.8.0 footage with the 1.8.1 finance fix. Example holdings and quote previews are labeled. [Watch the demo on YouTube](https://youtu.be/jU1giwmOUmk). See the [walkthrough](docs/submission.md) for the demonstrated flows.

## How CoinGecko API is used

[CoinGecko API](https://www.coingecko.com/en/api) supplies the core market, wallet and discovery data across Atlas. The Android client talks to the Atlas backend, which holds the provider credentials.

| Step | What the data does |
| --- | --- |
| Identify | [Search and scan](backend/research.mjs) match reviewed text against asset directories, market listings and onchain contracts. [Megafilter](backend/discovery.mjs) screens coins and pools when the configured plan supports it. |
| Evaluate | [Price history](backend/data.mjs) and [market levels](backend/levels.mjs) power charts, returns and tested price ranges. The app distinguishes recent streaming observations from snapshots. |
| Track wallets and portfolios | CoinGecko wallet balances, trades and available P&L support wallet monitoring. Prices value holdings and calculate portfolio exposure. |
| Inspect positioning | Reported derivatives data supplies funding rates and open interest. Onchain trades support sampled whale-activity reports. |
| Compare RWAs | CoinGecko identifies tokenized assets and issuers. Independent reference quotes and issuer calendars are labeled separately. |
| Settle | [Call scoring](backend/calls.mjs) stores the reference quote. At review it requests historical market-chart or pool OHLCV data near the deadline. Onchain calls retain the selected pool. Prices outside the ten-minute tolerance stay unscored. |
| Follow up | [Today](backend/personal.mjs), [notifications](docs/notifications.md) and [home-screen widgets](docs/android-widgets.md) bring the results, watchlists and tracked markets back to the phone. |

## How Solana Mobile is used

The project started from Solana Mobile's [Kotlin Compose Minimal template](https://templates.solanamobile.com/), identified in [the original scaffold metadata](mobile/package.json). The Android client uses [Mobile Wallet Adapter](mobile/app/src/main/java/com/atlascalls/app/AndroidWallet.kt) and [Seeker Connect](mobile/app/src/main/java/com/atlascalls/app/Wallet.kt). The wallet signs a one-time login challenge and a separate paper forecast. Atlas verifies both Ed25519 signatures, binds the challenge to the installation and wallet, and stores the decision off-chain. The server computes the outcome. The private journal notes stay outside the shared proof.

**Swap execution is separate and optional.** [Smart Swap](docs/swap.md) compares the routes returned by Jupiter, Raydium and eligible Orca pools, plus an optional 50/50 split. Atlas quotes include a 0.10% fee. Execution requires a configured fee recipient, a supported pair, a passing mainnet simulation and explicit wallet approval. Preview quotes demonstrate pricing only. An earlier 1 USDC mainnet swap to SOL delivered a 0.001 USDC fee. The demo uses an empty test wallet and stops at quote comparison.

## What was built from 1 December onwards

The [first public source snapshot](https://github.com/siyaind/atlas-calls/commit/445d2ae39c27fbc1d7ca45a64fc267ff54024516) is dated 14 December 2026. The work for the [Long Tail Seeker track](https://superteam.fun/earn/listing/long-tail-seeker-mobile-apps-with-coingecko-data) connects Android sharing and on-device OCR to CoinGecko research, wallet-signed forecasts, delayed scoring, private source records and home-screen follow-up. The December build includes historical replay, a separate forecast signature, source statistics, seven Android widgets, price alerts, opt-in Firebase delivery and wallet-scoped swap receipts. The same build also includes wallet monitoring, portfolio exposure, Ask Atlas, Megafilter, token and RWA analysis, swap comparison, private circles, and finance records. The repository snapshot date establishes when source was published. See the [walkthrough and verification notes](docs/submission.md).

## Run from source

Use Node.js 24, npm, JDK 21, Android SDK 37 with platform tools, and an Android 8+ device or emulator. Set `ANDROID_HOME` or configure `mobile/local.properties`. The Gradle wrapper is included. Use a separate emulator for debug builds because the release and debug apps have different signing certificates.

### Windows PowerShell

From the repository root, create a local configuration only if one does not already exist.

```powershell
if (!(Test-Path -LiteralPath backend/.env)) {
    Copy-Item -LiteralPath backend/.env.example -Destination backend/.env
}
```

Set `COINGECKO_API_KEY` and `COINGECKO_PLAN` in [the backend configuration](backend/.env.example). Use `demo` for a Demo key and `pro` for a paid key. Leave `PORT=8787` and `ATLAS_ENABLE_SWAPS=false` for local testing. Some endpoints require higher plan access. Keep secrets and signing keys outside Git and the APK.

```powershell
.\Start-Atlas.ps1 -Build -Install
```

The launcher builds `dist/Atlas-Calls-debug.apk`, installs backend dependencies, attempts to load the optional MiniLM model, starts the local service and forwards port 8787 over ADB. Keep the computer connected. With multiple devices, append `-Serial <device-id>`. Run `.\Start-Atlas.ps1` to reconnect or `.\Start-Atlas.ps1 -Restart -BackendOnly` to reload server settings.

### Manual setup and verification

With the same environment file and SDK, install both dependency sets, run the offline tests and start the backend.

```sh
npm ci --ignore-scripts --prefix backend
npm ci --ignore-scripts --prefix backend/swap-lib
node --test "backend/*.test.mjs"
node backend/server.mjs
```

In a second terminal, verify [local health](http://127.0.0.1:8787/health) and install the debug build.

```sh
adb reverse tcp:8787 tcp:8787
cd mobile
./gradlew :app:testDebugUnitTest :app:installDebug
adb shell am start -n com.atlascalls.app/.MainActivity
```

Use `gradlew.bat` on Windows. Run `node backend/install-model.mjs` from the repository root for optional checksum-verified [MiniLM](https://huggingface.co/Xenova/all-MiniLM-L6-v2) retrieval. Without the model, text ranking falls back to keyword matching. Provider checks via `node backend/live-check.mjs` consume API credits.

## Data, limits and further reading

Megafilter and some wallet/onchain features depend on CoinGecko plan access. Earnings and unlock calendars cover selected issuers. Reference prices, yields and exchange connectors depend on their respective providers and configuration. Empty, partial, stale and unconfigured states remain visible. No claims of complete market coverage or guaranteed notification timing are made.

- The debug backend binds to loopback. Protect `backend/local/` because its SQLite database holds personal records. See [installation data and erasure](docs/installation.md) and [production packaging](docs/vercel-release.md).
- On Google Play services devices, enable **Phone notifications** and **Server push** in Alerts settings. The server requests a check every five minutes for up to five due installations per run. Scheduling, network access and Android power settings can delay delivery. See [notification delivery](docs/notifications.md) for coverage and local setup.
- [Ask Atlas](docs/ask-atlas.md) covers deterministic market queries. [Market intelligence](docs/intelligence.md), [tokenized assets](docs/rwa.md), [portfolio](docs/portfolio.md), [risk and yield](docs/finance.md) and [circles](docs/community.md) describe optional features and their data sources.
- [Earlier verification notes](docs/verification.md) document the tested build and limitations. The [release checks](docs/submission.md#release-and-submission-checks) cover the current signed build.
