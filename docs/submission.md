# Atlas Calls · Seeker track

**Which token tips were worth following?** A trader gets a tip in a chat, shares it into Atlas, checks the market and records a forecast before the result is known. Atlas later compares the call with SOL or USD. The trader can see how often each private source was right, including the times sitting out would have been the better call.

[Project](https://atlascalls.xyz) · [Public APK](https://atlascalls.xyz/Atlas-Calls.apk) · [Source](https://github.com/siyaind/atlas-calls) · [Setup](../README.md) · [Track requirements](https://superteam.fun/earn/listing/long-tail-seeker-mobile-apps-with-coingecko-data)

This guide describes the signed Android 1.7.0 release. The download address serves the currently published build. Check the installed version before comparing it with this source. No public demo video or submission confirmation is attached here.

## Try it with an empty wallet

1. Install on Android 8 or later. For the signing steps, use a compatible Solana wallet on the same phone or the [Solana Mobile test wallet](https://github.com/solana-mobile/mobile-wallet-adapter/releases) on an isolated emulator. Keep the test wallet empty. See the [wallet test procedure](android-wallet-test.md).
2. Share a screenshot containing **Bitcoin $BTC** from Android Photos into Atlas. Review the extracted text, remove unrelated details and choose **Send to Atlas**. Select the Bitcoin listing. A ticker can refer to multiple assets.
3. Open **Calls → New call** and select Bitcoin. Choose **1h**, **SOL** and **Trail SOL**. Enter a memorable private source. The question is whether BTC's percentage return will be lower than SOL's over that hour.
4. Connect through **Android wallet** or **Seeker wallet**. Check the app identity and the account. The first message authenticates the wallet. Review the paper decision and approve the separate forecast message only if its asset, direction, duration and benchmark match. Stop on any verification warning, unexpected transaction or request to transfer funds.
5. The signed call is active until its review time. For an immediate example, use **Historical replay** on the form. Replays use a completed historical interval, require no signature and never count toward accuracy. With no signed history, the Calls screen also offers a one-hour SOL replay.
6. Return to **Calls** after the deadline or open the review notification if enabled. Look for the asset return, benchmark return, difference and price observation times. A closing price can be delayed or unavailable. Reconnect the signing wallet to view its private history after a cold start.

### Reading a result

For example, if BTC fell 3% and SOL fell 1%, the difference would be −2 percentage points. A **Trail SOL** forecast would be correct. Against USD, **Rise** and **Fall** compare the asset with a flat dollar. Ties and missing observations are excluded from the scored denominator. A correct call describes a forecast, without implying a realized trading profit.

## How CoinGecko API is used

| Product step | Evidence in the repository |
| --- | --- |
| Identify a token | [Android scanning](../mobile/app/src/main/java/com/atlascalls/app/Scan.kt) uses on-device OCR. Only the reviewed text is submitted for [matching and research](../backend/research.mjs). |
| Establish the reference | [Price adapters](../backend/data.mjs) use CoinGecko spot prices and timestamps. Onchain token calls select a pool and retain its address for review. |
| Test the forecast | [Calls](../backend/calls.mjs) requests historical prices for the scheduled close, including market-chart ranges or pool OHLCV. Observations outside the ten-minute tolerance do not receive a score. The background task retries missed reviews. |
| Revisit the record | [The signed journal](../mobile/app/src/main/java/com/atlascalls/app/Calls.kt) separates replays, pending decisions, unavailable observations, ties and scored calls. Source labels and notes are private journal fields. |

Market data by [CoinGecko API](https://www.coingecko.com/en/api). The backend holds the API key. Local configuration is documented in [the example environment file](../backend/.env.example). Historical data, asset coverage and rate limits depend on upstream availability and plan access.

## How Solana Mobile is used

The native Kotlin and Jetpack Compose app is based on the **Kotlin Compose Minimal** template from [Solana Mobile](https://templates.solanamobile.com/). [Template metadata](../mobile/package.json) and the [Android build](../mobile/app/build.gradle.kts) identify the starting point and dependencies. The [first repository snapshot](https://github.com/siyaind/atlas-calls/commit/445d2ae39c27fbc1d7ca45a64fc267ff54024516) is dated 14 December 2026 and already contains the app.

- [Wallet routing](../mobile/app/src/main/java/com/atlascalls/app/Wallet.kt) supports Seeker Connect and [Android Mobile Wallet Adapter](../mobile/app/src/main/java/com/atlascalls/app/AndroidWallet.kt). The app requests a signed sign-in challenge and a separate signed paper decision.
- [Server verification](../backend/calls.mjs) checks the Ed25519 signature, challenge expiry, device and wallet. The wallet signs the forecast and reference terms. The server records the acceptance time and calculates the eventual outcome. Paper decisions are stored off-chain and require no transaction fee.
- Android sharing, the camera, home-screen widgets and scheduled review notifications connect a chat tip with its later result. Delivery depends on device settings, network access and background scheduling.
- [Swap comparison](swap.md) is optional. Some routes are preview-only. The release review found unavailable fee accounts. No funded mainnet execution, fee settlement or physical Seeker test is claimed.

## Three-minute recording plan

| Time | Show on screen |
| --- | --- |
| 0:00–0:25 | A single tip in Android Photos, the share action and the reviewed text. |
| 0:25–0:55 | Confirm the asset, show its chart and name CoinGecko as the price source. |
| 0:55–1:45 | Set the forecast, horizon and source. Capture the genuine wallet connection, authentication request and separate forecast signature. Show the active record. |
| 1:45–2:30 | Open a previously settled call and explain the direction, benchmark and timestamps. If no settled call is available, explicitly identify the example as a historical replay. |
| 2:30–2:55 | Show the signed record or source breakdown and one Android widget. Close with the next question the trader can answer about a tip. |

## Release and submission checks

- [x] Download and install the production APK on a clean emulator. Version 1.7.0, build 12, package, certificate, published SHA-256 and backend version matched on 15 December 2026.
- [x] Verify the wallet association, sign-in and cancellation. Solana Mobile Fake Wallet showed successful verification on the installed public APK. Both authorization checks succeeded. Declining a fresh connection returned to the same token with the wallet disconnected.
- [ ] Repeat on physical hardware with a supported wallet, sign a paper decision, and reopen the scored result after its deadline. The [historical replay](screens/replay-1.7.png) is a separate demonstration.
- [ ] Verify CoinGecko attribution on data screens, sheets and widgets. Inspect the release archive and repository for secrets.
- [ ] Confirm the public README includes setup, sample environment, integration sections, APK link and two to four current screenshots. For an existing project, separately identify work built since 1 December.
- [ ] Record the installed app, keep the video under three minutes and verify public link access when signed out. Add the recording link to the entry.
- [ ] Confirm eligibility and the single-track selection with the entrant. Submit through the official listing and retain the confirmation.
