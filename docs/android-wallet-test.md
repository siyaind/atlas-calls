# Testing Atlas on a regular Android phone

Use Atlas Calls 1.6 or later. For a normal Android phone, install a wallet from [Solana Mobile's compatibility list](https://wallets.solanamobile.com/) on the same device. Create an empty test account in that wallet. No deposit is needed for sign-in or route comparison.

1. Tap **Connect → Android wallet** in Atlas. The **Seeker wallet** button is for the Seeker flow.
2. Check the requesting app and account in the wallet. Approve the connection, then review the message. It should say **Atlas Calls • Sign in on this device** and contain the wallet address, nonce and expiry. Decline unexpected requests, transfers or transaction approvals. Resolve any verification warnings before using personal accounts.
3. When Atlas returns, check the shortened address in the top bar. Tap it to inspect the full public address and disconnect. Check that a cold restart requires a new login.
4. Use **Today → Swap → Compare routes** to inspect SOL and USDC quotes. Check input, minimum output, fees, quote expiry and the reason for any preview restriction. Stop here for a zero-fund test.

A live trade also depends on a configured fee recipient, sufficient funds, a fresh verified route and explicit review. The fee recipient and the user's test account serve different purposes. Never share recovery phrases or private keys.

## Android wallet delivery in 1.7.1

For ordinary swaps, the Android wallet signs and sends the transaction. The review sheet shows **Your wallet signs and sends** and **Approve in wallet**. Jito, scheduled orders and Seeker still require sign-only support. Check the delivery method on the review sheet.

If approval returns no response, check the wallet activity and the receipt in Swap. The app searches for the reviewed message on Solana. A timeout can occur after submission. Do not approve a second trade until you have checked the first. Record the wallet version, approximate time, token pair, error and any public transaction ID when reporting a problem.

## Local development

Run the local backend on a dedicated test database with `ATLAS_ENABLE_SWAPS=false`. Forward the debug app's loopback port 8787 to that backend with adb reverse. A debug build has a different signing certificate from the public site. Use an isolated emulator with the [Solana Mobile test wallet](https://github.com/solana-mobile/mobile-wallet-adapter/releases) for debug testing. Never send funds to an emulator or test wallet.

On Android 14 and later, leave each prompt open for at least 12 seconds to exercise the cached-process freezer. Confirm that the short-lived wallet service runs during the request, the test server validates the signature, and the service exits. Repeat with a declined connection. The service never approves a request. Keep the debug and release signing certificates separate.
