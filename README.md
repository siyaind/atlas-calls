# Atlas Calls

**Which token tips were worth following?** Share a screenshot from a chat, identify the asset and record a forecast with your Solana wallet. When the call closes, see how the token performed against SOL or USD and which sources earned your trust.

[**Download the Android APK**](https://atlascalls.xyz/Atlas-Calls.apk) · [Website](https://atlascalls.xyz/) · [APK checksum](https://atlascalls.xyz/apk.sha256) · [Judge walkthrough](docs/submission.md)

**Android 1.8.1 · Build 15 · Kotlin and Jetpack Compose · Android 8+**

Version 1.8.1 fixes a crash when switching finance tabs. Version 1.8 adds opt-in Firebase delivery, [token unlock schedules](docs/unlocks.md) and [issuer earnings dates](docs/earnings.md). The calendars cover selected assets. Estimated dates, monthly windows and maximum amounts are labeled separately. Production continues to use private Vercel Blob storage with batched writes for eligible requests.

This is the source version. The APK and checksum links point to the latest published build. Check **Settings** for the installed version.

| Review the tip | Check the market | Track the call | Follow from home |
| :---: | :---: | :---: | :---: |
| <img src="docs/screens/scan-1.8.png" width="205" alt="Review text extracted on the phone before sending"> | <img src="docs/screens/asset-1.8.png" width="205" alt="Bitcoin market range and tested resistance"> | <img src="docs/screens/call-1.8.png" width="205" alt="One active BTC versus SOL call signed with Fake Wallet"> | <img src="docs/screens/widgets-1.8.png" width="205" alt="Android home screen with Bitcoin news and distance to resistance"> |

Captured on Android 1.8.0 with an example tip and an empty Solana Mobile test wallet. Prices and headlines are snapshots from 15 December 2026. Market data by [CoinGecko API](https://www.coingecko.com/en/api).

## Try it in three minutes

1. **Replay a completed hour.** On a fresh install, open **Calls → Replay the last priced hour**. A replay uses historical price observations and stays outside the signed record. No wallet or balance is needed.
2. **Check a tip.** Share a screenshot containing **Bitcoin $BTC** into Atlas. Review the extracted text before sending it for matching. Confirm the asset, especially if multiple tokens use the same ticker.
3. **Make a paper decision.** From **Calls → New call**, select Bitcoin, a duration of 1h, 4h or 24h, and a benchmark. Choose a direction. Optionally add a private source label and reason.
4. **Connect and sign.** Use a compatible Android wallet or Seeker wallet. Review the authentication message and the separate forecast message. Stop if the wallet reports an identity warning or asks for a transfer. See [wallet testing](docs/android-wallet-test.md).
5. **Check the result later.** Open the review notification or return to Calls. A signed decision needs the full chosen interval to elapse. The result shows the two returns and observation times. Missing reliable prices leave the call unscored.

A token that fell 3% while SOL fell 1% trailed SOL by two percentage points. **Trail SOL** was correct in this example. Ties, missing prices and replays do not count toward the hit rate. A paper decision moves no funds.

## How CoinGecko API is used

[CoinGecko API](https://www.coingecko.com/en/api) supplies the market data behind the decision journal. The Android client talks to the Atlas backend, which holds the provider credentials.

| Step | What the data does |
| --- | --- |
| Identify | [Search and scan](backend/research.mjs) match reviewed text against asset directories, market listings and onchain contracts. [Megafilter](backend/discovery.mjs) screens coins and pools when the configured plan supports it. |
| Evaluate | [Price history](backend/data.mjs) and [market levels](backend/levels.mjs) power charts, returns and tested price ranges. The app distinguishes recent streaming observations from snapshots. |
| Settle | [Call scoring](backend/calls.mjs) stores the reference quote. At review it requests historical market-chart or pool OHLCV data near the deadline. Onchain calls retain the selected pool. Prices outside the ten-minute tolerance stay unscored. |
| Follow up | [Today](backend/personal.mjs), [notifications](docs/notifications.md) and [home-screen widgets](docs/android-widgets.md) bring the results, watchlists and tracked markets back to the phone. |

## How Solana Mobile is used

The project started from Solana Mobile's [Kotlin Compose Minimal template](https://templates.solanamobile.com/), identified in [the original scaffold metadata](mobile/package.json). The Android client uses [Mobile Wallet Adapter](mobile/app/src/main/java/com/atlascalls/app/AndroidWallet.kt) and [Seeker Connect](mobile/app/src/main/java/com/atlascalls/app/Wallet.kt). The wallet signs a one-time login challenge and a separate paper forecast. Atlas verifies both Ed25519 signatures, binds the challenge to the installation and wallet, and stores the decision off-chain. The server computes the outcome. The private journal notes stay outside the shared proof.

**Swap execution is separate and optional.** [Smart Swap](docs/swap.md) compares the routes returned by Jupiter, Raydium and eligible Orca pools, plus an optional 50/50 split. Atlas quotes include a 0.10% fee. Execution requires a configured fee recipient, a supported pair, a passing mainnet simulation and explicit wallet approval. Preview quotes demonstrate pricing only. An earlier 1 USDC mainnet swap to SOL delivered a 0.001 USDC fee. The 1.8.0 demo uses an empty test wallet and stops at quote comparison.

## What was built during the hackathon

The [first public source snapshot](https://github.com/siyaind/atlas-calls/commit/445d2ae39c27fbc1d7ca45a64fc267ff54024516) is dated 14 December 2026. The work for the [Long Tail Seeker track](https://superteam.fun/earn/listing/long-tail-seeker-mobile-apps-with-coingecko-data) connects Android sharing and on-device OCR to CoinGecko research, wallet-signed forecasts, delayed scoring, private source records and home-screen follow-up. The December build includes historical replay, a separate forecast signature, source statistics, seven Android widgets, price alerts, opt-in Firebase delivery and wallet-scoped swap receipts. See the [recorded walkthrough and verification notes](docs/submission.md).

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

- The debug backend binds to loopback. Protect `backend/local/` because its SQLite database holds personal records. See [installation data and erasure](docs/installation.md) and [production packaging](docs/vercel-release.md).
- On Google Play services devices, enable **Phone notifications** and **Server push** in Alerts settings. The server requests a check every five minutes for up to five due installations per run. Scheduling, network access and Android power settings can delay delivery. See [notification delivery](docs/notifications.md) for coverage and local setup.
- [Ask Atlas](docs/ask-atlas.md) covers deterministic market queries. [Market intelligence](docs/intelligence.md), [tokenized assets](docs/rwa.md), [portfolio](docs/portfolio.md), [risk and yield](docs/finance.md) and [circles](docs/community.md) describe optional features and their data sources.
- [Earlier verification notes](docs/verification.md) document the tested build and limitations. The [release checks](docs/submission.md#release-and-submission-checks) cover the current signed build.
