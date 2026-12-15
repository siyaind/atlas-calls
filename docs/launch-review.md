# Atlas Calls launch review

**Decision** — Invite a small group to try the Android research and paper-call flow. Keep real-money trading out of the launch promise until it has passed end-to-end tests. The current website covers a smaller set of tasks than Android.

## The problem worth testing

Someone forwards a token in a group chat. Several projects use the same ticker. Which one did they mean? What evidence is there about the market? If I follow the idea on paper or pass on it, will I remember to check the result?

A useful first session ends with a specific asset and a recorded decision. A useful second session shows what happened, including comparison with a benchmark. The user should be able to say whether the decision held up and what they would investigate next.

## What to test with five Solana users

Use a test wallet, public examples and paper decisions. No funds are required. Ask each participant to bring one real public idea they would normally research. Avoid sending private chat content. Observe first and explain only after the test.

| Task | Evidence to collect |
| --- | --- |
| Share a ticker with several listings, then an exact mint | Did they notice the ambiguity? Did they select the intended contract? Treat any confident selection of the wrong contract as a blocker. |
| Explain the asset in their own words | Can they distinguish the market price from a swap quote and identify a liquidity or data limitation? |
| Record Follow or Pass on paper | Time from share to decision, where they hesitated and whether they understood the signature. |
| Review the result after an hour | Did they return without a personal reminder? Can they explain the benchmark, the outcome and any missing observation? |
| Bring a second idea within a week | Count actual repeat use. Ask what other tools they still needed and why. |

Proposed early targets are four of five completing the first task without help, zero wrong-contract decisions and three returning within a week to review or record another idea. These are proposed thresholds for improving the design. Five testers cannot establish demand.

## Priorities before broader release

1. Show the exact network and contract wherever a user chooses an asset. Tickers and logos are not proof of identity. Keep duplicate-symbol choices visible and distinguish an underlying asset from its tokenized versions.
2. Lead Today with pending or completed calls, meaningful watchlist moves and changes since the last visit. Separate transfers from price changes. Surface missing observations explicitly.
3. Make the original source, reason and comparison period easy to revisit. Ensure outcomes settle even without an active app session and that alerts reach a physical device.
4. Verify the wallet signature flow on a real Seeker, then independently test fees, quote expiry, rejected signatures, transaction confirmation and reconciliation before promoting native execution.

More integrations can wait until these tests show which steps people repeat.
