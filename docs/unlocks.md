# Token unlock coverage

The Android calendar reads GET /intelligence/unlocks. With TOKENOMIST_API_KEY configured, the server prefers [Tokenomist](https://tokenomist.ai/) upcoming cliff amounts. If access fails or no key is configured, it checks three public issuer schedules. The issuer feed is always partial. A missing token or empty result gives no assurance that other unlocks are absent.

| Asset | Public evidence | How to read the result |
| --- | --- | --- |
| STRK | [Starknet economics](https://docs.starknet.io/learn/protocol/strk) | Investors and early contributors can unlock up to 127 million tokens on each monthly 15th through March 2027. The issuer gives no time. |
| ZK | [ZK Nation lockups](https://docs.zknation.io/zk-token/zk-token) | After June 2025 through June 2028 the monthly cap is 0.8% of 21 billion, or up to 168 million ZK. The day and realized amount are unknown. |
| PYTH | [Distribution](https://docs.pyth.network/pyth-token/pyth-distribution), [issuer supply calculation](https://github.com/pyth-network/governance/blob/main/frontend/pages/api/v1/cmc/supply.ts), [clock and config](https://github.com/pyth-network/governance/blob/main/staking/app/api_utils.ts), [account layout](https://github.com/pyth-network/governance/blob/main/staking/programs/staking/src/state/global_config.rs) | The issuer divides 8.5 billion tokens into four annual tranches. The server reads the vesting anchor from the [finalized Solana config account](https://explorer.solana.com/address/6RYqefZNXXATuXrgXfSxi9rDj9JS1bi5CQkRwyyQ72Bd). The schedule uses 365-day periods. Distribution and sales may differ. |

Use source, url, type, detail and amountType on every event. Display maximum amounts with “up to”. The at field is a UTC millisecond sort key. For month precision show only the UTC month and year. For day precision show only the UTC date. Never set timed alerts on those boundaries. The server omits periods that have already begun.

Cache entries refresh hourly. Temporary failures can return flagged stale rows for up to 24 hours from checkedAt. Unavailable sources are named in note. When enabled is false, report a feed outage. In-memory caching is per running instance.

Live checks on 15 December 2026 returned 22 future rows across these three sources. The [CoinGecko endpoint index](https://docs.coingecko.com/llms.txt) had no dedicated vesting calendar. [DefiLlama emissions](https://github.com/DefiLlama/api-docs/blob/main/llms-pro.txt) requires Pro access. This integration uses neither credential for issuer checks.
