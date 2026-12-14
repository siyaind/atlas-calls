# Atlas Calls

Local Android app for researching crypto and tokenized assets, tracking one-hour paper decisions and comparing Solana swap routes.

## Run locally on Windows

The Android client uses a loopback connection forwarded over ADB. Leave the computer running and keep the device connected. No remote deployment is required.

1. Use Node.js 24, npm, JDK 21, Android SDK 37 with platform tools, and Android 8 or newer. The project uses the Gradle wrapper. Configure the SDK in mobile/local.properties or ANDROID_HOME.
2. Use the existing backend/.env. On a fresh checkout copy [the example](backend/.env.example) to that path first. Leave PORT at 8787. The launcher installs the locked backend dependencies and downloads the checksum-verified MiniLM model if absent.
3. Start a local Android emulator or authorize USB debugging on a phone. Run the following commands from this folder in PowerShell. With more than one device, append `-Serial <device-id>` to select one.

```powershell
# Build and install on first use
.\Start-Atlas.ps1 -Build -Install

# Reconnect after plugging the device back in
.\Start-Atlas.ps1

# Reinstall the last local build
.\Start-Atlas.ps1 -Install

# Reload changed backend credentials without launching Android
.\Start-Atlas.ps1 -Restart -BackendOnly
```

The build creates `dist/Atlas-Calls-debug.apk` locally. This debug build expects a trusted development computer. Android stores an installation identifier and temporary camera captures. The local SQLite file in backend/local holds device records, call history, wallet relationships, invitations and portfolio data. Restrict access to this directory. The service binds to 127.0.0.1 only. Logs and the local process ID are under backend/local. The health check is [available locally](http://127.0.0.1:8787/health).

## Feature guides

- [Portfolio history and supported networks](docs/portfolio.md)
- [Whale alerts, liquidation activity, sentiment and research](docs/intelligence.md)
- [Underlying assets, reference prices, distributions and correlations](docs/rwa.md)
- [Public profiles, private circles and reputation](docs/community.md)
- [Exchanges, yield, risk models and CSV records](docs/finance.md)
- [Route comparisons, fees, orders and bridge quotes](docs/swap.md)
- [Local verification, screenshots and outstanding checks](docs/verification.md)

## Product guide

| Area | How to use it |
| --- | --- |
| Today | View global market cap, volume, BTC dominance, sentiment, movers among the displayed market leaders and RWA quotes. Select a row to open its market page. |
| Search | Enter a name, ticker, CoinGecko ID or contract. Search combines the CoinGecko coin and RWA directories with search and on-chain pool results. Use More results to continue. Confirm the network and contract when symbols collide. |
| Scan to Know | Use Camera, Files or Link. The Files action accepts photos and PDFs. Android sharing accepts text, images and PDFs. Shared links require confirmation. Bundled ML Kit recognizes Latin text locally. The app sends up to 12,000 characters to the local server. Names, ticker signals and explicit cashtags are matched against the catalog. Selected addresses and unresolved cashtags can be queried with CoinGecko. The original image stays on the phone. |
| Overview | Hold or slide across the chart to inspect historical prices. Switch chart periods, watch an asset, open research, compare RWA issuers, start a paper call or open a supported Solana swap. A missing metric means the source did not supply usable data. |
| Calls | Connect through a compatible Solana Mobile Wallet Adapter wallet and sign the login challenge. Follow predicts outperformance against SOL, Pass predicts underperformance. SOL uses USD as its benchmark. Review and sign the paper decision. The server checks due calls every minute for 24 hours. Opening Calls retries unpriced outcomes. Ties and unavailable data do not count toward accuracy. Replay checks a past period without adding a record. |
| Markets, portfolio and alerts | Browse markets and watchlists. Track manual holdings and one Solana address and one EVM address. Set price rules and allow notifications for background alerts. Android schedules periodic work at roughly 15-minute intervals and may delay it. The backend connection must be available. |
| Intelligence | Open an asset's perpetuals, funding, open interest, holder breakdown and tracked wallet activity. Research summarizes observed figures. Ask a question or a follow-up in Research. Local retrieval and the optional external model use the observed metrics. Holder size alone does not establish trading skill. |
| Real-world assets | Compare tokenized prices across issuers, check supported reference prices and upcoming earnings, and inspect portfolio exposure. Reference prices can be delayed or from a closed market. Review the source and timestamp. |
| Circles | Browse opt-in public call records, follow callers and review rankings. Create a private group or join with a single-use invitation. Members on the same backend can opt in to sharing future paper records. View signed-call results and personal Follow and Pass statistics. Verification proves control of the signing wallet. |
| Risk and yield | Explore and save yield pools, review concentrations and stress scenarios, import balances, or sync read-only Kraken, Binance, Coinbase or OKX accounts. CSV uses one positive quantity per unique CoinGecko ID, up to 100 positions. Yield tracking does not move funds. |

Example CSV

```csv
id,quantity
bitcoin,0.005
solana,2
```

## Live prices, discovery and reading

Overview subscribes to CoinGecko [coin prices](https://docs.coingecko.com/websocket/cgsimpleprice) or [on-chain token prices](https://docs.coingecko.com/websocket/onchainsimpletokenprice) while visible. A foreground client receives ticks from the local backend. Inactive connections expire. The Snapshot label identifies REST data, including RWA prices. The chart cursor shows local time and the move since the first plotted value.

Markets → For you compares seven-day hourly log returns for saved or manually held coins with a set of market leaders. The displayed r is the Pearson correlation. The view falls back to trending or related RWA discovery without usable coin history. Differences in sample times can affect the result.

Scan processes up to eight PDF pages and 12,000 characters. Use a public HTTPS link to extract readable text from a static webpage. Sites may block access or require scripts. Scans do not submit passwords or cookies. Link requests are limited to public IPv4 destinations. Uploaded files remain on Android. Read brief ranks passages locally. Send to AI explicitly submits the article and question to your configured provider when available. Avoid sharing private documents.

The local service uses a [MiniLM sentence embedding model](https://huggingface.co/Xenova/all-MiniLM-L6-v2) under Apache 2.0. Run `node backend/install-model.mjs` to restore verified weights and the vocabulary. This model retrieves relevant passages and market facts. Unavailable models fall back to lexical ranking. External generative answers use the AI configuration below. Asset research can use four prior turns and current aggregate observations. Clear removes the active conversation from view.

## Smart Swap

Select the input and output mints, amount, slippage and routing mode. Best quote prioritizes simulated routes when available, then compares output, minimum and hop count. Jupiter and Raydium can use overlapping liquidity. Quotes are time-limited and a comparison covers only the routes that responded.

Adaptive uses a local nearest-neighbor model. It estimates output shortfall from past successful simulations on the same pair and venue, using order size, impact and hops. It stores one observation per venue and pair per minute for up to seven days. Both venues need at least five comparable observations. Until then, the app uses best quote. The estimate is bounded by the quoted minimum and quoted output. The comparison discloses any difference below the top quote. This is experimental and has no live fill record. Language model output cannot select, sign or submit a transaction.

Atlas charges 10 basis points (0.10%), rounded down to whole atomic units. A 10 USDC input routes 9.99 USDC and charges 0.01 USDC. For other inputs sold into SOL or USDC, Atlas can take the fee in the output asset based on the gross quote. See the [fee table](docs/swap.md) for the exact rule. Network fees and account deposits are separate. The recipient must have an associated token account for any SPL fee asset.

An executable quote requires enabled swaps, a valid fee recipient, a connected wallet, a mainnet RPC and a passing wallet simulation. Execution is limited to supported single-transaction native SOL and standard SPL routes. Token-2022 is preview-only. The server checks balances, fee, minimum output and transaction size. The client displays a review before asking the wallet to sign. The server verifies the exact message and payer signature before submission. A submitted transaction can still fail. Check the signature in the explorer before taking further action on uncertain status.

## Integrations and privacy

| Server-only setting | Purpose |
| --- | --- |
| COINGECKO_API_KEY and COINGECKO_PLAN | CoinGecko market data, history, on-chain markets, wallets, derivatives and RWAs. Set the plan to demo for a Demo key. The available history, networks, plan limits and pool coverage vary. |
| SOLANA_RPC_URL, JUPITER_API_KEY, ATLAS_ENABLE_SWAPS and ATLAS_FEE_WALLET | Mainnet RPC, Jupiter build API, execution switch and recipient. Raydium provides the second route source. Set the switch to false for preview-only operation. |
| AI_BASE_URL, AI_MODEL and optional AI_API_KEY | OpenAI-compatible chat completions endpoint. A configured endpoint receives research questions with aggregate data or numeric route comparisons. The local fallback produces metric summaries and route explanations. See the other integrations in [the exchange guide](docs/finance.md). |
| FINNHUB_API_KEY | Optional earnings calendar. Supported reference prices use Gold API and Yahoo Finance chart data. The latter is unofficial and availability varies. |
| DEFILLAMA_API_KEY | Optional paid yield feed. The public DeFiLlama feed works without a key. |
| KRAKEN_API_KEY, KRAKEN_API_SECRET and KRAKEN_OWNER_WALLET | Optional private balance sync for the matching signed-in wallet. Use a key restricted to balance queries. CSV imports are independent. |

Keep private keys and seed phrases out of the project. The app uses Seeker Connect with in-memory wallet authorization. A cold app start requires a fresh connection. The local identity atlas-calls.localhost has no published Android Digital Asset Links. Treat this as a development build. Before public distribution, verify the domain and release signing, review the swap implementation independently, and secure any remote service and user data.

## Verification

Run `node --test backend/*.test.mjs` for the offline test suite. Test fixtures use ephemeral keys and mocked providers. The local model test runs if weights are installed. Run `node backend/live-check.mjs` for the network suite, which uses provider credits. For live checks use the app's market and quote views. A wallet signature on a paper decision does not transfer assets. A mainnet swap is a separate action.

See [the local verification notes](docs/verification.md) for the tested paths and limitations.
