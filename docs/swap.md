# Smart Swap

The Solana flow supports review and wallet approval. It has passed unsigned mainnet quote checks and offline tests. Funded execution, fee settlement and relay behavior still need independent review and a funded test.

## Route comparison

1. Open Swap from Today or a supported token. Choose the input and output mints, amount and slippage. Verify the full token addresses during review.
2. Best quote compares net output, then minimum output and hop count. Wallet-simulated routes have priority. Adaptive uses recent simulation shortfalls when enough observations exist.
3. Enable 50/50 split to request an additional pair of half-size quotes. The first leg uses Jupiter and the second uses Raydium. For an odd number of input units the second leg receives the extra unit. Atlas excludes overlapping or unidentified pools. It sums both legs' minimum output and checks the overall slippage bound. The displayed impact is the larger leg impact. The app can offer this split for wallet approval only if both legs fit and simulate successfully in a single Solana transaction. It compares this one split with full-size routes. Other ratios might produce a better outcome.
4. Select Jito MEV for optional relay submission. Atlas sends the signed message to the [Jito single-transaction endpoint](https://docs.jito.wtf/lowlatencytxnsend/#sendtransaction) with no public RPC fallback. The service documents that it skips preflight, so Atlas requires the selected wallet simulation before review. This mode uses standard single-transaction submission, no additional tip and no bundle-only option. Transaction ordering, confirmation and protection against MEV cannot be guaranteed. The configured RPC still handles simulation, account lookup and signature status.
5. Compare routes, check the minimum amount, fees, recipient and relay on the review sheet, then approve in the wallet. The server checks the exact signed message and transaction ID. An uncertain result includes the expected signature for the explorer. Check that signature before attempting another transaction.

## 0.10% Atlas fee

| Pair | Transfer in the swap transaction |
| --- | --- |
| SOL or USDC input | 10 basis points of input, deducted before routing |
| Another input into SOL or USDC | A fixed 10 basis points of the quoted gross output, deducted after the swap. Both output and minimum displayed to the user already account for this amount. The effective percentage can differ when the actual fill changes. |
| Other pairs | 10 basis points of input. An existing recipient token account for the input mint is required. |

All amounts round down to whole atomic units. The server rejects fees smaller than one unit. A split pays a single Atlas fee. The fee recipient needs an existing account for each SPL fee mint. A native SOL transfer to a new recipient must meet the current minimum balance. Atlas never increases the fee to create the fee account. Network costs and any deposit for the user's own destination account are separate. These rules avoid holding a new fee token on most SOL and USDC pairs. Atlas does not automatically trade collected fees.

## Orders

Orders are private to the installation and stored on the local server. Each order needs a fresh quote and wallet approval. No order places funds in custody. Android can delay the periodic checks and the local backend must be reachable.

- A limit order specifies the total minimum receive amount for a fixed quantity. Notifications use the minimum after slippage and fees. A subsequent quote can change. Review checks the limit again and drops quotes below the saved threshold.
- Recurring requests have a 1, 7 or 30 day interval, with the first due date one interval after creation. Each confirmed fill advances to the next scheduled date. Missed intervals are skipped. The service cannot automatically sign a transaction.
- Use Review to load a saved pair with its quantity and slippage locked. Use Compare routes to obtain a new quote. Clear exits the review without deleting the saved order. Remove deletes the local request.
- Status checks reconcile submitted or uncertain transactions against Solana by signature. Duplicate and stale claims are rejected. A failed or uncertain submission cannot start another execution automatically. A pending status after a server restart requires checking the transaction ID.

## Bridge quotes

The Bridge tab compares indicative USDC routes from Solana to Base, Arbitrum or Ethereum. Atlas uses [LI.FI route comparison](https://docs.li.fi/llms.txt) with no sender or recipient address. The preview deducts a hypothetical Atlas input fee, requests 0.5% slippage and orders results by estimated received USDC. Network gas estimates appear separately when available. Quoted routes expire after 30 seconds. Cross-chain transactions and fee collection are disabled in this preview.

## Local tests

Run `node --test backend/orders.test.mjs backend/swap.test.mjs` from the repository root. The test suite covers fee arithmetic, pool overlap, altered signed messages, signature identity, order isolation, duplicate claims, cancellation, minimum checks, delayed schedules, unrelated wallet account writes and bridge token filtering.
