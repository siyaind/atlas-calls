# Caller network

The Public tab reads profiles and signed activity from the connected local Atlas server. This is a shared directory for devices using the same backend. No external social network is contacted.

## Visibility

- Default visibility is private. A signed wallet session can publish a display name and wallet address. Only decisions quoted after that opt-in and recorded after its database boundary qualify. Updating the name preserves that boundary. Each wallet has its own public address. Display names are unverified and may repeat.
- Public profiles reveal the signed message, wallet address, signature, quote, times, decision and tracked outcome. Publishing covers **all future signed decisions** until the user makes the profile private. Turning off publication removes public results, profile and incoming follows. It cannot retract copies already seen or saved. Later opt-in starts a new visible period. Records can therefore be incomplete, and a new wallet can start fresh.
- Private circles use separate invitation and sharing settings. Turning on circle sharing alone does not publish any record. A signed decision created while both settings are active is visible to both audiences. A one-use invitation expires after 24 hours or when the owner creates a replacement.
- The Activity tab shows the latest 50 public calls. Following filters the latest 50 from followed callers. Each profile shows up to 50 recent calls. Rankings use the whole current public period. Open a record to inspect its signed evidence.
- For you prioritizes profiles discussing markets in your latest 50 signed decisions or your followed callers’ public histories. The server matches full market keys. Ties use leaderboard order. The overlap and follow state are private to the active wallet. With no matching history, the list defaults to eligible public callers in leaderboard order. Following someone never copies a trade.

## Reputation

Atlas rechecks each published Ed25519 signature against its stored market, decision and benchmark. The wallet signs the original choice. The local server records acceptance time and calculates the one-hour outcome, so settlement prices and timestamps still depend on that server. Authenticated visits refresh overdue calls for up to three public wallets at a time. Guests can read the most recently scored state.

Scored calls have an observed win or miss against the chosen benchmark. A successful Follow means the asset beat its benchmark and a successful Pass means it underperformed. A tie, pending call or missing observation gets no credit and no penalty. Pass is a recorded decision and does not simulate a short position.

1. Compute a 95% Wilson lower confidence bound for the observed win rate. This reduces the weight of a small sample.
2. For each miss, measure the magnitude of the return difference from the benchmark in percentage points, capped at 100. Set wins to zero. The root mean square across scored decisions gives the downside measure.
3. Multiply the lower bound by 100 and divide by `1 + downside / 10`. Round to one decimal. Fewer than three scored decisions leaves a caller unranked. The 10-point scaling and three-call threshold are product choices.
4. Break equal scores by scored count, total calls and wallet address. The score is a descriptive ranking of recorded decisions. It estimates neither investment returns nor future probabilities.

## Local tests

Run `node --test backend/community.test.mjs backend/calls.test.mjs`. Integration tests cover wallet challenges, privacy boundaries, invitations, publication, follow permissions, matching, signature tampering, stale prices and risk-adjusted ranking.
