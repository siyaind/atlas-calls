# Finance

## Exchange balances

Each connector supports one server-configured account and one authorized Solana wallet. Put credentials in the local backend environment only. For each venue set `<VENUE>_OWNER_WALLET` to the exact public address that should have access. A signed wallet session for that address is required to fetch, display or remove a venue snapshot. A fee recipient address does not grant access. The app never asks for exchange credentials.

| Venue | Additional server variables | Data read |
| --- | --- | --- |
| [Binance](https://developers.binance.com/en/docs/products/spot/rest-api/account-endpoints) | `BINANCE_API_KEY`, `BINANCE_API_SECRET` | Spot free and locked balances via HMAC |
| [Coinbase](https://docs.cdp.coinbase.com/api-reference/advanced-trade-api/rest-api/accounts/list-accounts) | `COINBASE_API_KEY`, `COINBASE_API_SECRET` | Advanced Trade available balances plus holds, up to 12 pages of 250 accounts |
| [Kraken](https://docs.kraken.com/api-reference/account-data/get-account-balance) | `KRAKEN_API_KEY`, `KRAKEN_API_SECRET` | Spot Balance with Query Funds permission |
| [OKX](https://www.okx.com/docs-v5/en/#trading-account-rest-api-get-balance) | `OKX_API_KEY`, `OKX_API_SECRET`, `OKX_PASSPHRASE` | Trading account cash balances from the global API |

Use uppercase venue names in the variable names, for example `BINANCE_OWNER_WALLET`. Use dedicated read-only keys with trading and withdrawals disabled. Coinbase uses a [CDP ECDSA key](https://docs.cdp.coinbase.com/coinbase-app/authentication-authorization/api-key-authentication) with the full key name and P-256 private PEM. Literal `\n` sequences are accepted. Restart the backend after changing credentials. The server uses fixed provider URLs and rejects redirects. Regional hosts and separate subaccounts are outside this integration.

Sync replaces one snapshot in the local backend SQLite database. A failed request keeps the previous snapshot. Remove clears that snapshot. Before assigning another exchange account to the same wallet, remove the previous snapshot. Revocation at the exchange is separate. Quantities are point-in-time, while supported assets are repriced in USD on refresh. Unrecognized codes remain visible without a price.

The device-scoped CSV snapshot requires 1–100 unique CoinGecko IDs with positive decimal quantities, up to 12,000 characters. The header is optional. Use `usd` for USD cash.

```csv
id,quantity
solana,3.2
usd-coin,50
usd,12
```

Risk totals add portfolio positions, manual snapshots and synced balances. Avoid entering the same holding in multiple sources.

## Yield

[DefiLlama](https://github.com/DefiLlama/api-docs/blob/main/llms-free.txt) pool listings are cached for ten minutes. Search by symbol, chain or project. Saved pools belong to the installation. Pool history shows up to 90 APY observations. The free endpoints are deprecated and may become unavailable. Configure `DEFILLAMA_API_KEY` for the paid endpoints.

Alternatives require a single exposure, one matching contract address on the same chain, no reported impermanent loss risk, no outlier flag, and available base and 30-day mean APY. A candidate needs at least $1 million TVL, a higher 30-day mean, and a current base APY at least as high. The screen lists up to three by descending 30-day mean. This comparison excludes costs, withdrawal limits and protocol risk. It never moves funds.

## Records and annual CSV

Record actual yield credits with the amount and, when known, gross USD on the credit date. The monthly bars and yearly total use only entered USD amounts for Yield entries. The unpriced count identifies missing valuations. Rates in the Yield tab do not create earnings. Fees have a separate column.

The ledger is stored in backend SQLite. Signed sessions use the wallet ledger. Without a wallet, the app uses the installation ledger protected by the device identifier. Switching scope leaves each ledger separate. Keep the database, device identifier and exported files private.

The Android document picker saves a UTF-8 CSV for one UTC calendar year. It includes manual buys, sells, transfers, fees and yield. Optionally include [CoinGecko-indexed Solana trades](https://docs.coingecko.com/reference/wallet-trades) for the signed wallet. This requires API plan access and uses 30-day windows and pagination. A full year requires at least 13 provider requests without cache hits. Exports fail on upstream errors, pagination loops or more than 5,000 unique indexed trades. The default feed excludes anomalous trades. Indexed legs can share a transaction hash. The export deduplicates provider IDs only. Reconcile duplicates with manual entries and fill in missing fees or other transactions separately. Balance snapshots do not contain exchange trade history. The export provides transaction records only, without tax calculations or filing forms.

## Risk model

The risk screen uses priced positive holdings. It aggregates matching asset IDs or matching chain and contract pairs, calculates top weights and sums squared percentage weights for HHI. The stress slider applies one instantaneous shock to one holding or all non-cash holdings. USD cash stays flat.

Historical risk uses the eight largest eligible holdings and up to 90 completed UTC daily returns from [CoinGecko price history](https://docs.coingecko.com/reference/coins-id-market-chart). Coverage is the priced share used, with weights rescaled over that subset. The calculation holds current weights constant, treats cash returns as zero, skips gaps and requires at least 30 common daily returns. Annualized volatility uses sample standard deviation times the square root of 365. The one-day 95% historical VaR is the smallest loss among the worst 5% of days rounded up to a whole number of days. Expected shortfall averages that same tail. Both loss measures are floored at zero. Historical estimates omit borrowing, leverage, slippage, liquidity and changes in position size.

Run `node --test backend/finance.test.mjs` from the project root. Tests use in-memory SQLite, mock exchange responses and generated test credentials.
