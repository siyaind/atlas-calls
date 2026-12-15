# Atlas Calls release

The Android release uses https://atlascalls.xyz/api. Debug builds use the local API. A clean repository checkout contains source and public verification metadata. Release signing material, APKs, private environment values and model weights are separate.

## Version 1.8.1

Build 15 fixes a finance-tab crash. A retained lazy-list builder could observe a new tab value while rendering the previous response. Capturing the tab alongside that response keeps each layout consistent. An emulator regression test repeatedly switches Risk, Yield and Exchanges after loading the risk response. The signed release was also checked against the live API.

## Version 1.8.0

Build 14 adds [issuer earnings dates](earnings.md), [unlock calendars](unlocks.md), and [opt-in push delivery](notifications.md). Deploy the updated API before enabling the alert scheduler. Confirm the Android configuration matches the intended project without logging the response. Check an anonymous dispatch request returns HTTP 401 and confirm the authenticated workflow reports aggregate counts. Verify delivery and opt-out on a Google Play services installation.

The same private storage path remains in use. Check write conflicts, queue limits and delivery latency after rollout. No database migration is required.

## Version 1.7.1

Build 13 adds Android wallet delivery for standard swaps, specific adapter errors and read-only receipt recovery at `POST /swap/reconcile`. Keep this endpoint available for pending receipts. Jito, scheduled orders and Seeker retain the previous submission path. Regression checks cover message and payer matching, missing responses, failed transactions and invalid IDs. The downloaded package should match SHA-256 `74F891F4C4807639BD58DCF0318B77503BC5EFFF5EAB89D7E7F83F4F392E83EA`. A funded Solflare approval and settlement remain unverified.

## Version 1.7.0

Production validation on 15 December 2026 covered 144 backend tests, 18 Android unit tests, release lint and 12 Android instrumentation tests including the live scanner, widget feeds and widget host. The downloaded APK matched SHA-256 `D626561853EFDA109ECC18EAE3EF4F1F2A60C992CDC75F06FE08791A1D61761E`. On an isolated emulator, Solana Mobile Fake Wallet verified the domain and the sign-in message succeeded. A separate declined connection kept the current analysis open. No transaction was signed or submitted. Both SOL and USDC input quotes were previews. Firebase push was disabled.

Keep the static association file in source control. The sync script copies its JSON to the server bundle. The Vercel ignore rule excludes the static file from deployment so the dedicated endpoint can return the exact media type. After every release check the public HTTP response as well as the local certificate.

Android version code 12 adds scheduled outcome reviews, private source statistics, clearer paper decisions and per-wallet swap receipts on the device. The backend must expose `/calls/review`, `/swap/status` and `/swap/readiness` before distributing this build. The public APK, SHA-256 file and API release string should be verified together after deployment.

[Fake Wallet's Android verifier](https://github.com/solana-mobile/digital-asset-links-android/blob/main/digitalassetlinks/src/main/java/com/solana/digitalassetlinks/URISourceVerifier.java) expects HTTP 200, no redirects and an exact `application/json` media type for [the domain association](https://atlascalls.xyz/.well-known/assetlinks.json). A charset suffix can fail that check. Confirm the raw response and compare the package and certificate to the signed artifact. Repeat authorization with the installed release. A successful association lookup alone cannot establish that a wallet will accept it.

## Backend

Run `web/sync.ps1` after backend changes. It copies server modules and applies the persistent swap review adapter. Run `npm ci` in `web` and check the handler with `node --no-experimental-require-module -e "import('./api/index.mjs')"`. Deploy from `web` only.

Keep CoinGecko, Jupiter, RPC and fee settings in Vercel production environment variables. The linked private Blob store holds a SQLite snapshot. Writes use the previously read ETag and skip uploads when the SQLite bytes are unchanged. Concurrent updates can return HTTP 409. Refresh stale data before retrying. Never automatically repeat a trade submission. Monitor snapshot size, Blob transfer, API latency and HTTP 409 and 503 rates as traffic grows.

### Offline concurrency regression

From the repository root, install the two backend dependency sets described in the [README](../README.md#manual-setup-and-verification) and run the following command on Node.js 24.

```sh
node --test backend/storage-load.test.mjs
```

On 15 December 2026 the [synthetic test](../backend/storage-load.test.mjs) exercised the [Vercel handler](../web/api/index.mjs), [retry policy](../backend/storage.mjs), SQLite files, watchlist writes and installation exports. The test replaces the Blob client with an in-memory versioned object, uses the backend source modules in place of generated copies and directs temporary files to a fresh sandbox. It disables network fetches and uses no production or staging credentials, records or storage.

On each server instance, watchlist additions and monitoring priority updates made with an installation ID alone share a short queue. After a 3 ms collection window each batch of up to 16 requests uses a single fresh read and conditional write. A SQLite savepoint isolates each installation's validation errors. A failed database operation rolls back the batch. Successful responses wait for storage acknowledgement. Up to 128 requests can wait, and a request waiting over four seconds is rejected with HTTP 503 when its turn arrives.

Only these batches and unsigned portfolio and price rule reads can replay after a confirmed conditional write rejection. Each attempt reads fresh bytes. There are at most three attempts. The handler never retries a wallet session, authentication, removal, erasure, push check, submission, checkpoint, timeout or uncertain storage failure. Concurrent read-only operations can reuse a single pending download. Each request opens its own database and checks its own credentials. No responses are shared. Completion of a write detaches any previous download.

| Scenario | Observed result |
| --- | --- |
| 100 simultaneous watchlist additions on one instance | All 100 saved in seven downloads and seven conditional writes with no conflicts. |
| Two independent instances each adding 16 more installations | Both initial reads saw one version. One batch retried after the ETag mismatch and all 32 additions were saved. |
| Mixed additions and priority updates with one invalid asset | Valid entries saved together. The invalid entry returned HTTP 400 and created no record. |
| Repeated unchanged watchlist entry | No additional Blob write. |
| 137 concurrent installation exports | One in-flight download, zero writes and each response contained only its own expected assets. |
| Permanently stale write | HTTP 409 after three attempts. The rejected record remained absent. |
| Rejected erasure and watchlist removal | Both returned HTTP 409 after one attempt each. Original data remained intact. |
| Lost acknowledgement after saving | HTTP 503 without replay. A separate export verified that the update had persisted. |
| 129 simultaneous queue entries | The 129th received HTTP 503. A new update succeeded after the queue drained. |

The cross-instance case synchronizes the first reads only and adds 15 ms to each retry read. The simulated lost acknowledgement produces one expected storage error log.

These measurements do not predict production throughput or the proportion of users who will see conflicts. Independent instances still contend on the same object. The test starts with a seeded object and excludes simultaneous first creation, actual provider latency, SDK error translation, throttling, multi-region behavior, push delivery and transaction submission.

The handler refreshes due paper calls on authenticated visits to Today or Calls. Vercel Cron also requests /api/settle daily at 02:15 UTC with CRON_SECRET. The scheduled pass is bounded and does not guarantee settlement at the exact deadline. Android schedules a due-time review for each accepted call. A seven-day link between the signing installation and that call permits a limited outcome lookup. The worker has no signing authority or wallet session. Missing observations remain unscored and are retried with backoff.

Run `node backend/install-model.mjs` before syncing a new checkout. The deployment includes MiniLM for selecting source passages. The market summary uses calculations on reported data. Free-form AI answers require the separate AI settings. Stock earnings coverage requires a configured data provider.

Website quotes are previews. Jupiter opens separately and uses its own quote. Atlas fees apply only to successful Atlas swaps.

## Version 1.1.0

Android version code 5. Signed APK SHA-256 `A00E4DEDC924368974A53E41AC819DFB57469F6827BF40A77DB31A1BBBAFE4DF`.

The dashboard compares consecutive complete snapshots in the same wallet scope. Price effects use opening quantities. The remainder includes changes in balances and manual edits. This estimate does not classify individual transfers or calculate realized profit. Private call notes stay outside the shared proof. Public reputation uses the original one-hour benchmark rules.

## Android

Back up the release keystore and its password securely. The local password file uses Windows account protection. Copying that file alone to a different computer is insufficient. Never commit signing material.

Increment both `versionCode` and `versionName` in `mobile/app/build.gradle.kts`. Run `gradlew.bat :app:assembleRelease` from mobile and sign the APK with the original release key into `web/public/Atlas-Calls.apk`. A debug installation with a different certificate cannot be updated in place. Preserve its local data before removing it.

Before deploying, run `./web/sync-release.ps1` from the repository root. It checks the packaged version against Gradle and the signing certificate against the Android asset links. It archives the previous live copy, refreshes `dist/Atlas-Calls-live.apk` and its versioned copy, and synchronizes the checksums, download names, size and API release string. The stable URL remains available for QR codes. Android Settings reports the version embedded in the installed package. Downloading a file alone does not update it.

Verify the deployed APK hash, certificate association, API health, market results, watchlist persistence and swap previews. A quote does not establish that a wallet can sign or settle a trade.

## Version 1.2.0

The signed Android build uses atlascalls.xyz. Today and Portfolio open Track wallet directly. Tracking a public address keeps its positions separate from portfolio totals. Open a token and select Set alert to create an above or below USD target. Manage rules under Alerts. Android checks in the background at roughly 15-minute intervals or longer, subject to notification permission, network access and power limits.

## Version 1.2.1

Price alert presets retain at least five significant digits where needed and round larger prices to cents. Wallet holdings load in groups of 15. The server also compares direct Orca quotes for eligible pairs. See [Smart Swap](swap.md) for routing details.

## Version 1.4.0

Today and Markets link directly to Megafilter. The floating Ask button opens device-scoped questions and accepts optional token context. Portfolio queries require loading the private state snapshot. Public discovery stays stateless. See [Ask Atlas](ask-atlas.md) for question examples and coverage limits.

The analysis page opens on seven days of chart history with potential support and resistance and separate 24-hour statistics. Test each chart period on both listed coins and on-chain tokens. Test Ask with and without a token context, and verify exposure isolation between different device IDs.
