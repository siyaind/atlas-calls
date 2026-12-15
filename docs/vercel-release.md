# Atlas Calls release

The Android release uses https://atlascalls.xyz/api. Debug builds use the local API. A clean repository checkout contains source and public verification metadata. Release signing material, APKs, private environment values and model weights are separate.

## Version 1.7.1

Build 13 adds Android wallet delivery for standard swaps, specific adapter errors and read-only receipt recovery at `POST /swap/reconcile`. Keep this endpoint available for pending receipts. Jito, scheduled orders and Seeker retain the previous submission path. Regression checks cover message and payer matching, missing responses, failed transactions and invalid IDs. The downloaded package should match SHA-256 `74F891F4C4807639BD58DCF0318B77503BC5EFFF5EAB89D7E7F83F4F392E83EA`. A funded Solflare approval and settlement remain unverified.

## Version 1.7.0

Production validation on 15 December 2026 covered 144 backend tests, 18 Android unit tests, release lint and 12 Android instrumentation tests including the live scanner, widget feeds and widget host. The downloaded APK matched SHA-256 `D626561853EFDA109ECC18EAE3EF4F1F2A60C992CDC75F06FE08791A1D61761E`. On an isolated emulator, Solana Mobile Fake Wallet verified the domain and the sign-in message succeeded. A separate declined connection kept the current analysis open. No transaction was signed or submitted. Both SOL and USDC input quotes were previews. Firebase push was disabled.

Keep the static association file in source control. The sync script copies its JSON to the server bundle. The Vercel ignore rule excludes the static file from deployment so the dedicated endpoint can return the exact media type. After every release check the public HTTP response as well as the local certificate.

Android version code 12 adds scheduled outcome reviews, private source statistics, clearer paper decisions and per-wallet swap receipts on the device. The backend must expose `/calls/review`, `/swap/status` and `/swap/readiness` before distributing this build. The public APK, SHA-256 file and API release string should be verified together after deployment.

[Fake Wallet's Android verifier](https://github.com/solana-mobile/digital-asset-links-android/blob/main/digitalassetlinks/src/main/java/com/solana/digitalassetlinks/URISourceVerifier.java) expects HTTP 200, no redirects and an exact `application/json` media type for [the domain association](https://atlascalls.xyz/.well-known/assetlinks.json). A charset suffix can fail that check. Confirm the raw response and compare the package and certificate to the signed artifact. Repeat authorization with the installed release. A successful association lookup alone cannot establish that a wallet will accept it.

## Backend

Run `web/sync.ps1` after backend changes. It copies server modules and applies the persistent swap review adapter. Run `npm ci` in `web` and check the handler with `node --no-experimental-require-module -e "import('./api/index.mjs')"`. Deploy from `web` only.

Keep CoinGecko, Jupiter, RPC and fee settings in Vercel production environment variables. The linked private Blob store holds a SQLite snapshot. Each stateful request reads the snapshot and conditionally writes a new version. Concurrent updates can return HTTP 409. Refresh stale data before retrying. Never automatically repeat a trade submission. Use a transactional database before scaling concurrent writes.

### Offline concurrency regression

From the repository root, install the two backend dependency sets described in the [README](../README.md#manual-setup-and-verification) and run the following command on Node.js 24.

```sh
node --test backend/storage-load.test.mjs
```

On 15 December 2026 the [synthetic test](../backend/storage-load.test.mjs) exercised the [Vercel handler](../web/api/index.mjs), [retry policy](../backend/storage.mjs), SQLite files, watchlist writes and installation exports. The test replaces the Blob client with an in-memory versioned object, uses the backend source modules in place of generated copies and directs temporary files to a fresh sandbox. It disables network fetches and uses no production or staging credentials, records or storage.

Initial requests run concurrently. After a rejected conditional write, watchlist and notification-priority updates queue their retries within the current server instance. The queue covers the fresh read, database change and conditional write. Each retry still requires a matching ETag. The queue accepts up to 32 active or waiting retries. A retry waiting over eight seconds is rejected when its turn arrives. At most three attempts are permitted per request. Submission, erasure, manual portfolio changes, wallet changes and alert mutations receive no automatic retry.

| Scenario | Observed result |
| --- | --- |
| Two writers read one snapshot | Both saved. One needed a fresh read and a second write attempt. |
| Twelve simultaneous first reads on one instance | All 12 saved. One succeeded immediately and 11 succeeded on their first retry. Only one retry was in flight at a time. |
| Version comparison forcibly rejected on every write for a sixteenth user | The handler returned HTTP 409 after three attempts. All 15 previously accepted installations exported only their own expected asset and the rejected installation remained empty. |
| Two independent retry queues facing repeated conflicts | Both stopped after three attempts with HTTP 409. A subsequent notification-priority retry succeeded. |
| Repeated unchanged watchlist entry and read-only exports | No additional Blob writes. |
| A forced version conflict during synthetic installation erasure | One attempt returned HTTP 409 and the original record remained intact. |

The load case synchronizes the first reads only and adds 15 ms to each retry read. A comparison run with the queue bypassed saved six of 12 updates and returned six conflicts, with seven concurrent retries at peak. Random backoff and machine timing affect those baseline counts. The regression test requires all 12 saves with the queue active.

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
