# Atlas Calls Android 1.4.0 · Build 9

Reviewed 15 December 2026 against the public Android download, local source, saved Android screenshots, and the production API.

**Recommendation — Run a small research beta.** Atlas already helps someone identify a token, investigate a move, and set an alert. The biggest gap for everyday use is knowing what changed while the app was closed. Hold the trading launch until both fee paths work and a signed trade has been verified end to end.

## What someone can do today

| User goal | What I verified | Where the experience breaks |
|---|---|---|
| Follow a public wallet | Today → Track wallet and Portfolio → Track wallet open the tracker directly. Scan can prefill a recognized address. The picker supports Solana and seven EVM networks. | A saved wallet has no Android home-screen widget or automatic trade notifications. |
| Understand a wallet | The screen can show a priced total, holdings, realized and unrealized P&L, and up to ten recent trades. It distinguishes partial balances and unavailable history. | A trade row shows side, venue, time and USD value. It leaves out the asset pair, quantities, and transaction link. The report has no last-successful-refresh timestamp. |
| Understand a token | The SOL screen shows a chart, repeated price zones, number of tests, a written summary, Watch and Set alert. SOL and BTC research returned 169 samples each for the weekly view. | On the saved SOL screen, the 1W chart is falling while the headline shows a green +0.32% for 24h. The weekly change of −5.94% appears below. Give the selected interval the headline. |
| Find opportunities | Today → Megafilter opens Coins and Pools. A coin screen with a volume floor and market cap ceiling returned 20 rows. A Base pool screen excluding honeypots also returned 20. | Combined funding and open interest checks run after pagination. One search returned 5 matches from 20 examined. The page qualifier is present and should stay prominent. |
| Act on a quote | Both directions returned Jupiter, Raydium, Orca and a split option, with a 10 basis point fee. | Both sample quotes failed fee-account checks. The app displays the reason and disables signing. |

## Why the wallet experience matters

The user who follows a wallet has a recurring question **“What did they do since I last checked?”** Today they must reopen the app, pick an address, and interpret incomplete trade rows. A large change in USD balance alone could come from a price move, transfer or trade.

The tracker saves a network and public address per installation. Opening the screen, switching the selection, or pressing Refresh requests a report. The personal portfolio uses separate records. Keeping followed wallets separate prevents someone else's holdings from changing the user's exposure. Ask should respect that distinction and use the selected wallet when explicitly requested.

The Android background job checks price rules and notices. Those notices cover large trades for selected tokens, premium rules, and orders. They do not monitor each followed address. Periodic work is scheduled at 15 minutes and can run later under [Android scheduling rules](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work). A threshold touched and reversed between checks can be missed.

### First widget I would build

Start with one configurable **4 × 2 wallet widget**. Let someone pin a saved wallet and network from its detail screen.

1. Show an alias, network, last updated time and a refresh control. Hide amounts by default and let each widget remember its privacy setting.
2. Show the most recent confirmed swap with both assets and quantities when available. When the provider only reports a balance change, label it as such. Keep the previous successful snapshot visible with a stale indicator on failure. Never replace missing data with zero.
3. Open the exact wallet and activity tab on tap. Removing the wallet should clear its widget data. Two instances must retain independent selections.
4. Offer optional trade alerts separately. Deduplicate with network, transaction ID and event index. Test missed intervals, duplicate events, partial coverage, offline recovery and more than ten trades between refreshes.

The first dependency is a useful activity record shared by the app and widget. A watchlist widget can follow once refresh and privacy behavior have been tested on a phone.

## Ask Atlas production checks

| Question | Observed behavior | What to improve |
|---|---|---|
| SOL support and resistance | Reported no repeated weekly support and identified a resistance zone. The one-day research window had both levels. | Keep the time window explicit. Preserve the ability to return no level. |
| SOL funding and whales | Returned a funding rate and net selling in a sample of swaps. | Keep sample size, network and period close to the headline. These trades alone cannot identify an owner. |
| Compare SOL and ETH funding | Ranked the assets by 24-hour price performance in the headline. Funding appeared in the rows. | Lead with the requested metric and make venue and interval differences clear. |
| Compare SOL vs ETH over 7 days | Returned a seven-day performance comparison. | Use this as a regression test for time windows. |
| What did my tracked wallet buy today? | Asked whether I wanted price, support or resistance. | Resolve the active wallet or present a wallet picker. If there is no history, say so. |
| How much did my wallet make today? | Returned the same unrelated price question. | Ask which wallet and distinguish transfers, value changes and trading P&L. |
| Show me the best performing tokens in my portfolio | Treated “performing tokens” as an asset name. | Recognize a ranking request before looking up ticker names. |
| Portfolio exposure to SOL | Correctly reported no holdings on a fresh device identity. | Repeat with a known portfolio, including unpriced assets. |
| BTC whale activity | Reported no mapped trading contract. | Label the coverage gap without implying there was no activity. |

Some combined requests took roughly nine seconds during a small concurrent run. A repeat exposure question took under one second. These are individual client timings. Measure response times across more requests before diagnosing the cause.

## Release priorities

1. **Before claiming live trading**, resolve the recipient checks. A 0.01 SOL → USDC preview reported an inactive SOL fee account. A 1 USDC → SOL preview reported a missing USDC fee account. Both checks run independently of wallet authentication. Verify the intended recipient, route simulation, wallet approval and rejection, final amounts and actual fee receipt in a controlled test. No money was moved in this review.
2. **Before promoting wallet tracking**, add transaction identity, token amounts, timestamps and coverage to the activity feed. Reuse that data in the widget and in Ask. Verify that a transfer never appears as profit or a purchase.
3. **Before wider distribution**, automate the core Android paths and test on a physical device. Exercise intermittent connectivity, notification permissions, process death and an upgrade over the previous APK. Check recovery of device-scoped lists after reinstall before promising sync.
4. **Before scaling refresh traffic**, load-test concurrent saves. Stateful requests fetch a shared SQLite file from private Blob storage and conditionally replace it on changes. Concurrent writes can produce a retry response. No collision was observed in this review.

For the beta, give five users a public address and no instructions. Measure how many can identify the last swap, open the relevant token, set an alert, and find the same wallet the next day. Record wrong answers as well as completion time.

## Evidence and limits

The [public APK](https://atlascalls.xyz/Atlas-Calls.apk?v=1.4.0) and local web release matched SHA-256 `ACFE7480E4BD287518602B8F934D65DBB199069E5FE8A7644D270F4953AFC34F`. The packaged manifest contains no app widget provider. The production health response reported 1.4.0. The backend test rerun passed 114 of 114. Existing Android unit reports recorded nine passes, including one example test. No phone or emulator was connected during this review. I used saved screen captures, inspected the wallet flow in source, and did not connect a personal wallet, sign transactions, or verify notification delivery.

| Area | Source locations |
|---|---|
| Wallet and device identity | `mobile/app/src/main/java/com/atlascalls/app/WalletTracker.kt` lines 16–200, `Core.kt` lines 24–39, `backend/intelligence.mjs` lines 104–131, `backend/everyday.mjs` lines 159–181 and 229–233 |
| Background activity | `Alerts.kt` lines 49–54 and 123–129, `backend/tasks.mjs` lines 20–36, `backend/intelligence-feeds.mjs` lines 61–73 |
| Analysis and discovery | `LiveChart.kt` lines 55–61, `backend/levels.mjs`, `backend/market-questions.mjs` lines 238–270, `backend/discovery.mjs` lines 145–155 |
| Swap and persistence | `Swap.kt` lines 71 and 302, `backend/swap.mjs` lines 333–403, `web/api/index.mjs` lines 57–90 |
