# Stock earnings in Atlas Calls

The [RWA comparison endpoint](../backend/rwa.mjs) returns the underlying company's next earnings event within 90 days. Its [issuer calendar](../backend/earnings.mjs) works without an additional earnings API key, including when the separate stock quote is unavailable. CoinGecko still supplies the underlying stock identity and tokenized products.

**Coverage is a dated snapshot.** On 15 December 2026 the calendar contained events for ten stocks. It does not automatically discover new issuer announcements. Dates expire after the listed UTC calendar day. Recheck the linked issuer before relying on a date. Atlas never infers an upcoming date from a past filing.

| Company | Event in the reviewed window | Primary source |
| --- | --- | --- |
| Accenture | 17 Dec 2026, before open | [Results notice](https://newsroom.accenture.com/news/2026/accenture-to-announce-first-quarter-fiscal-2027-results) |
| Micron Technology | 17 Dec 2026 | [Results notice](https://investors.micron.com/news/press-release/2026/Micron-Technology-to-Report-Fiscal-First-Quarter-Results-on-December-17-2026/) |
| Nike | 17 Dec 2026, after close | [Results notice](https://investors.nike.com/news-events/press-releases/detail/580/nike-inc-announces-second-quarter-fiscal-2027-earnings-and-conference-call) |
| Citigroup | 14 Jan 2027, earnings call | [Investor events](https://www.citigroup.com/global/investors/events-and-presentations) |
| JPMorgan Chase | 14 Jan 2027, before open | [Release schedule](https://jpmorganchaseco.gcs-web.com/news-releases/news-release-details/jpmorganchase-announces-conference-calls-review-first-quarter/) |
| Morgan Stanley | 14 Jan 2027, before open | [Results notice](https://www.morganstanley.com/press-releases/morgan-stanley-schedules-4q-and-fy-2026-investor-call) |
| Wells Fargo | 14 Jan 2027, expected, before open | [Expected release dates](https://newsroom.wf.com/news-releases/news-details/2026/Wells-Fargo-Updates-2026-Earnings-Release-Date-Information/default.aspx) |
| Bank of America | 15 Jan 2027, before open | [Financial reporting dates](https://newsroom.bankofamerica.com/content/newsroom/press-releases/2026/03/bank-of-america-announces-fourth-quarter-2026-and-quarterly-2027) |
| Goldman Sachs | 19 Jan 2027, before open | [Results notice](https://www.goldmansachs.com/pressroom/press-releases/2025/updated-conference-call-number-for-4q25-and-2026-earnings-results) |
| ASML | 27 Jan 2027 | [Financial calendar, page 25](https://ourbrand.asml.com/asset/468514ab-2a25-42be-a284-1560ebebcb6a/Stat#page=25) |

Announced later reporting dates are also included where available for [JPMorgan Chase](https://jpmorganchaseco.gcs-web.com/news-releases/news-release-details/jpmorganchase-updates-2027-earnings-release-date-information/), [Wells Fargo](https://newsroom.wf.com/news-releases/news-details/2026/Wells-Fargo-Announces-2027-Earnings-Release-Date-Information/default.aspx), [Goldman Sachs](https://www.goldmansachs.com/pressroom/press-releases/2026/conference-call-dates-to-announce-2027-earnings-results), [Citigroup](https://www.citigroup.com/global/news/press-release/2026/citi-2027-quarterly-earnings-calls) and [Bank of America](https://newsroom.bankofamerica.com/content/newsroom/press-releases/2026/03/bank-of-america-announces-fourth-quarter-2026-and-quarterly-2027).

Twelve other listings provide an investor-relations link when a date is unknown. These include Apple, Microsoft, Nvidia, Amazon, Tesla, AMD, both Alphabet classes, Meta, Netflix, Intel and Broadcom. The implementation stores issuer announcements and links only. It does not import estimates from commercial calendar web pages. For example, [MarketBeat’s usage terms](https://www.marketbeat.com/terms/) restrict commercial data reuse.

## Reading the response

The calendar contains a status, source, optional source URL, coverage note and optional event. A scheduled event has a primary-source announcement. An estimated event has an expected or unconfirmed date. Only a scheduled event should be considered for reminders. The event period can identify an earnings call where the publication time is unknown.

With `FINNHUB_API_KEY` configured, a matched US stock reference permits a [Finnhub earnings calendar](https://finnhub.io/docs/api/earnings-calendar) request. A firm issuer announcement takes precedence over a conflicting vendor date. A matching date can carry an EPS estimate credited to Finnhub. Vendor-only dates remain labeled estimated. A successful response with no matching event returns `none`. A failed request without an issuer fallback returns `unavailable`. A listing without verified coverage returns `unsupported`. None of these states establishes that a company has no upcoming earnings.

## Updating and checking coverage

Match the CoinGecko stock ID, symbol and company name, check the issuer announcement for revisions and update the review date and source link with each calendar refresh. Keep tentative dates marked estimated. Run `node --test backend/earnings.test.mjs backend/rwa.test.mjs`.

On 15 December 2026 all 22 listed identities matched the live CoinGecko RWA directory. The comparison handler was also exercised with live CoinGecko responses and the independent exchange quote disabled. Nike returned a scheduled date, Wells Fargo an expected date and Apple an issuer link without a date. The Finnhub paths were tested with synthetic responses.
