# Smart Swap

An earlier mainnet test swapped 1 USDC to SOL and delivered 0.001 USDC to the fee recipient. This verifies fee collection for that transaction only. Version 1.8.0 was checked with quotes in both directions and a recording using an empty test wallet. No funds moved in the demo. Individual routes, relay behavior and fee-account readiness can change.

## Route comparison

Atlas requests full-size quotes from Jupiter and Raydium and also checks direct [Orca Whirlpool](https://github.com/orca-so/whirlpools) pools for standard SPL tokens. The Orca adapter queries on-chain pool and tick data across ten fee-tier indices and compares exact-input estimates. It skips unsupported pools, partial fills and quotes that take more than 3.5 seconds. The same pool might also appear inside an aggregator route. The best available quote can change before approval.

Orca instructions are built locally. The swap minimum is checked in raw token units before the Atlas output fee, when applicable. The app only offers a transaction after simulation for the connected wallet. The website shows previews. Its external Jupiter link requests a separate transaction.

1. Open Swap from Today or a supported token. Choose the input and output mints, amount and slippage. Verify the full token addresses during review.
2. Best quote compares net output, then minimum output and hop count. Wallet-simulated routes have priority. Adaptive uses recent simulation shortfalls when enough observations exist.
3. Enable 50/50 split to request an additional pair of half-size quotes. The first leg uses Jupiter and the second uses Raydium. For an odd number of input units the second leg receives the extra unit. Atlas excludes overlapping or unidentified pools. It sums both legs' minimum output and checks the overall slippage bound. The displayed impact is the larger leg impact. The app can offer this split for wallet approval only if both legs fit and simulate successfully in a single Solana transaction. It compares this one split with full-size routes. Other ratios might produce a better outcome.
4. Select Jito MEV for optional relay submission. Atlas sends the signed message to the [Jito single-transaction endpoint](https://docs.jito.wtf/lowlatencytxnsend/#sendtransaction) with no public RPC fallback. The service documents that it skips preflight, so Atlas requires the selected wallet simulation before review. This mode uses standard single-transaction submission, no additional tip and no bundle-only option. Transaction ordering, confirmation and protection against MEV cannot be guaranteed. The configured RPC still handles simulation, account lookup and signature status.
5. Compare routes and check the minimum amount, fees, recipient and relay on the review sheet. In version 1.7.1, ordinary Android wallet swaps use the [Mobile Wallet Adapter sign-and-send request](https://github.com/solana-mobile/mobile-wallet-adapter/blob/main/spec/spec.md). The review says **Your wallet signs and sends**. Check the wallet's final transaction before approving. The wallet controls submission and can finish after the Atlas quote timer expires. Atlas never falls back to a second submission.
6. Jito, reminder orders and the separate Seeker connection retain the signing-only flow. They require a wallet that supports it. The Atlas server checks the signed message against the original proposal before submission. Never switch delivery methods to retry a pending transaction.

## 0.10% Atlas fee

| Pair | Transfer in the swap transaction |
| --- | --- |
| SOL or USDC input | 10 basis points of input, deducted before routing |
| Another input into SOL or USDC | A fixed 10 basis points of the quoted gross output, deducted after the swap. Both output and minimum displayed to the user already account for this amount. The effective percentage can differ when the actual fill changes. |
| Other pairs | 10 basis points of input. An existing recipient token account for the input mint is required. |

All amounts round down to whole atomic units. The server rejects fees smaller than one unit. A split pays a single Atlas fee. The fee recipient needs an existing account for each SPL fee mint. A native SOL transfer to a new recipient must meet the current minimum balance. Atlas never increases the fee to create the fee account. Network costs and any deposit for the user's own destination account are separate. These rules avoid holding a new fee token on most SOL and USDC pairs. Atlas does not automatically trade collected fees.

## Receipts and recovery

When the wallet sends, Atlas first saves the review summary and a SHA-256 hash of the unsigned transaction message on the device. The public transaction ID is added if the wallet returns one. The read-only recovery endpoint checks the exact message hash and fee payer on the confirmed chain. When Android receives no ID it checks the wallet's five most recent transactions. A changed message, a missing RPC record or a transaction outside this window can leave the outcome unknown. Check wallet activity before any repeat attempt.

When Atlas submits, the app saves the expected transaction ID and review summary on the device before submission. Both paths retain the newest 20 receipts and older unresolved entries, grouped by wallet. Signed transaction bytes and session tokens are excluded. Reconnect the same wallet and open Swap to check unsettled receipts. Clearing application data removes this local history.

Status checks use public signatures and output mints. When confirmed transaction metadata is available, the receipt shows the wallet's net output, network charge and applicable account deposit. If an ID is absent from the RPC index, the result stays uncertain. A repeated swap on the same pair requires acknowledging the unresolved transaction. Check the explorer before retrying. Atlas never resubmits automatically.

## Swap reminders

Reminders are private to the installation and stored on the configured backend. Each swap needs a fresh quote and wallet approval. Android can delay the periodic checks and the backend must be reachable.

- A target reminder specifies the total minimum receive amount for a fixed quantity. Notifications use the minimum after slippage and fees. A subsequent quote can change. Review checks the target again and drops quotes below the saved threshold.
- Recurring requests have a 1, 7 or 30 day interval, with the first due date one interval after creation. Each confirmed fill advances to the next scheduled date. Missed intervals are skipped. The service cannot automatically sign a transaction.
- Use Review to load a saved pair with its quantity and slippage locked. Use Compare routes to obtain a new quote. Clear exits the review without deleting the saved reminder. Remove deletes the reminder unless submission is in progress or unresolved.
- Status checks reconcile submitted or uncertain transactions against Solana by signature. Duplicate and stale claims are rejected. A failed or uncertain submission cannot start another execution automatically. A pending status after a server restart requires checking the transaction ID.

## Bridge quotes

The Bridge tab compares indicative USDC routes from Solana to Base, Arbitrum or Ethereum. Atlas uses [LI.FI route comparison](https://docs.li.fi/llms.txt) with no sender or recipient address. The preview deducts a hypothetical Atlas input fee, requests 0.5% slippage and orders results by estimated received USDC. Network gas estimates appear separately when available. Quoted routes expire after 30 seconds. Cross-chain transactions and fee collection are disabled in this preview.

## Local tests

Run `node --test backend/orders.test.mjs backend/swap.test.mjs backend/orca.test.mjs` from the repository root. The test suite covers fee arithmetic, pool overlap, Orca instruction amounts, altered signed messages, signature identity, order isolation, duplicate claims, cancellation, minimum checks, delayed schedules, unrelated wallet account writes and bridge token filtering.
