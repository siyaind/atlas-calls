# Atlas Calls · Seeker track

**Which token tips were worth following?** A trader gets a tip in a chat, shares it into Atlas, checks the market and records a forecast before the result is known. Atlas later compares the call with SOL or USD. The trader can see how often each private source was right, including the times sitting out would have been the better call.

[Project](https://atlascalls.xyz) · [Public APK](https://atlascalls.xyz/Atlas-Calls.apk) · [Source](https://github.com/siyaind/atlas-calls) · [Setup](../README.md) · [Track requirements](https://superteam.fun/earn/listing/long-tail-seeker-mobile-apps-with-coingecko-data)

The walkthrough uses **Android 1.8.0, build 14** and the production API. It was recorded on an Android emulator with Solana Mobile Fake Wallet. A physical Seeker is optional under the [track rules](https://superteam.fun/earn/listing/long-tail-seeker-mobile-apps-with-coingecko-data/).

## Try it with an empty wallet

1. Install on Android 8 or later. For the signing steps, use a compatible Solana wallet on the same phone or the [Solana Mobile test wallet](https://github.com/solana-mobile/mobile-wallet-adapter/releases) on an isolated emulator. Keep the test wallet empty. See the [wallet test procedure](android-wallet-test.md).
2. Open **Today → Scan → Files** and select a screenshot containing **Bitcoin $BTC**. You can also share it directly from Photos. Review the extracted text, remove unrelated details and choose **Send to Atlas**. Select the Bitcoin listing. A ticker can refer to multiple assets.
3. Open **Calls → New call** and select Bitcoin. Choose **1h**, **SOL** and **Beat SOL**. Enter a memorable private source. The question is whether BTC's percentage return will be higher than SOL's over that hour.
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
- [Swap comparison](swap.md) is optional. The empty test wallet received three indicative quotes. It had no spendable balance and the recording contains no trade.

## Demo walkthrough

| Video time | What to look for |
| --- | --- |
| 0:00–0:24 | An example forecast arrives as a screenshot. On-device text recognition lets the trader review the text before sending it. |
| 0:24–0:46 | Multiple listings share the BTC ticker. Choose Bitcoin, inspect the seven-day range, add it to the watchlist and save a price alert. |
| 0:46–0:59 | Ask Atlas shows tested resistance, funding rates and open interest. |
| 0:59–1:12 | Set a one-hour BTC versus SOL forecast and label the source privately. |
| 1:12–1:39 | Fake Wallet verifies Atlas, signs the login and then signs the separate paper decision. The active record shows the entry and review time. |
| 1:39–1:55 | A separate historical replay compares an earlier hour. BTC fell 0.45% and SOL fell 0.28%. BTC trailed by 0.17 percentage points. This replay is excluded from accuracy. |
| 1:55–2:08 | Smart Swap compares three quotes for 10 USDC to SOL. No transaction is signed. |
| 2:08–2:30 | Pin news and price levels to the Android home screen. Tap the Bitcoin level to reopen the market view. |

## Release and submission checks

- The production API, public APK, checksum and signing certificate matched 1.8.0 on 15 December 2026. Both clean installation and the update from 1.7.1 were exercised.
- The signed release connected through Mobile Wallet Adapter on an emulator. Fake Wallet verified the domain, signed the login and signed a separate one-hour BTC versus SOL decision. Atlas accepted it as active.
- The recording uses an example note, a private test source label and actual screens from the installed app. Waiting time is shortened. Historical replay appears after the signing sequence for explanation.
- 163 backend tests, 24 Android unit tests and 12 emulator tests passed. The release was checked for common credential patterns. The README includes the setup, example configuration, integrations, hackathon work and four screenshots.
- The walkthrough demonstrates a test wallet. Physical Seeker behavior and funded execution on this particular build have not been verified.
