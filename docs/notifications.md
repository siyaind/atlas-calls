# Atlas Calls Android alerts

Open **Alerts**. **Inbox** shows dated messages and unread counts for this installation. Tap a message to open the associated view or an HTTPS article. Android notification taps open Atlas first. Dismiss an individual row or clear the inbox without deleting any rules. **Price rules** supports creating, pausing, editing and deleting thresholds. Token pages also have a price alert action.

## Delivery

Use **Settings** to choose Alert, Digest or Off for each subscription. Alert delivers individual updates or one summary for a burst of more than three. Digest waits for the next daily summary. Quiet hours defer phone alerts and leave inbox entries visible. The times use the phone's local clock. Equal start and end times disable the quiet window. Read items leave the queue. Turning off phone notifications retains the in-app inbox. Android channel controls can also silence individual categories.

The device checks while online via WorkManager. The requested interval is 15 minutes. Battery saving, network availability and Android scheduling can delay checks. Changes between observations may go unnoticed. The manual refresh action queues a check. The morning and evening summaries use the first successful observation in the selected hour or the next three hours. Opening the app after a long absence may add older messages silently.

| Source | Trigger and coverage |
| --- | --- |
| Prices | Crossing an active target, with rearming when the price leaves the triggering side |
| Whale trades and RWA premiums | Saved rules from a token or RWA page. Gap alerts require both quotes within 20 minutes and regular trading hours for shares |
| Swap reminders and calls | Saved order thresholds or intervals, and scheduled paper call reviews. No automatic signing or execution |
| Watchlist | Up to five listed coins, pinned first. New headlines, breaks through a prior seven-day support or resistance zone, changes in reported funding including sign flips, and one-hour open interest threshold crossings |
| Liquidations | Available on the live chart only. No unattended alerts |
| Wallets | Up to four tracked wallets, pinned first. Latest ten reported swaps each, subject to the USD minimum. Transfers and trades without a reported value are excluded |
| Portfolio | Valued manual holdings and saved balance sources. Includes deposits, withdrawals and quantity edits. Incomplete totals and empty portfolios are skipped |
| Calendar | BLS and Fed calendars by default. Pinned Events widgets supply their configured sources instead, including unlocks and earnings when available. Date-only earnings use the US Eastern calendar day |
| New matches | Changes detected on a pinned New Matches widget refresh. The first sample establishes a baseline |

Wallet, news and market comparisons establish a baseline before alerting. These and portfolio change alerts require the updated API. If unavailable, Atlas attempts the existing price and rule endpoints. The phone retains 150 inbox rows and up to 1,200 recent IDs in app-private storage. The server returns up to 120 recent events per installation, trimmed to seven days on evaluation. Clearing the inbox is local. No cross-device read synchronization.

## Coverage and delivery

Open **Alerts → Settings → Monitoring coverage** to review the included coins and addresses, pin priorities or explicitly include a connected Solana address. Saving that address replaces the previous Solana balance source and keeps monitoring after disconnecting. Wallet trade subscriptions and portfolio balance sources are managed separately. Pinning affects alerts only.

**Last full check** advances when all scheduled sources due for that check report success. Missing feeds are listed separately. A completed check cannot guarantee that an event occurred within the provider's sample window. A muted subscription can be enabled again under Settings.

## Optional server push

Without Firebase settings the app uses scheduled background checks. Server push is opt-in and applies to server rules only. It sends a data-only wake signal with no trade, balance, address or headline inside the payload. Android fetches the installation's inbox and applies local settings. Delivery is best effort.

1. Register Android package `com.atlascalls.app` in Firebase and enable the Cloud Messaging HTTP v1 API. Use an Android client key restricted for the release package and signing certificate.
2. Set `FIREBASE_ANDROID_APP_ID` and `FIREBASE_ANDROID_API_KEY` on the backend. Only the public Android configuration goes to the phone. Set `FIREBASE_SERVICE_ACCOUNT_JSON` using a private server secret with FCM send permission. Keep it out of source, chat, logs and the APK.
3. Configure a private `CRON_SECRET`. Schedule authenticated GET requests to `/api/notifications/dispatch` on Vercel or `/notifications/dispatch` on the local server with an Authorization header using the Bearer scheme. The existing daily settlement job is separate. Use a cadence allowed by the hosting plan. A call checks up to five due installations active in the past 30 days. Limit batch overlap and monitor API credit usage and storage conflicts before scaling.
4. Enable phone notifications and Server push on a Google Play services device. Confirm registration, generate a disposable price alert and check the inbox and system tray. Test opt-out and quiet hours. Registration alone does not confirm that the scheduler is running.

See [FCM server authorization](https://firebase.google.com/docs/cloud-messaging/auth-server) and [Android message delivery](https://firebase.google.com/docs/cloud-messaging/android/receive).
