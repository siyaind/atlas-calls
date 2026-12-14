# Real-world asset research

Open Markets → RWA, choose an underlying asset and compare its issuer tokens. Selecting an issuer opens the token page. One underlying can map to several products and networks. Exposure uses listed CoinGecko IDs or exact network and contract matches, plus any manually entered underlying position.

## Data coverage

- [CoinGecko RWA data](https://docs.coingecko.com/reference/rwas-id) supplies the tokenized aggregate, issuer list, network mappings and market metadata. Entries without a trading price remain discoverable.
- The unofficial Yahoo Finance chart feed supplies USD regular-session share prices for recognized US stocks and ETFs. The match requires a compatible exchange, ticker, instrument class and issuer name. Tickers with a share-class suffix are mapped to the Yahoo format. Dates can refer to the last completed session.
- Gold API provides USD spot prices per troy ounce for gold, silver, platinum and palladium when available. Unverified commodity futures are left without a reference.
- Finnhub earnings use the optional server setting FINNHUB_API_KEY for the next matching event within 90 days. No earnings are invented when the feed is unavailable.

## Quote gaps and alerts

Atlas compares each quoted token and the aggregate to **one reference share or ounce**. The nominal percentage difference is 100 × (token price ÷ reference price − 1). A positive difference appears as a premium and a negative difference as a discount. Check issuer terms for fractional backing, rebasing, fees, conversion ratios or claims on income. The nominal comparison does not establish a redemption value. Closed markets and delayed or asynchronous prints can produce large differences.

Select Alert beside a price to save an absolute threshold. A 2% rule fires at a premium or discount of at least 2%. A rule rearms once the absolute gap falls below the threshold. Select its threshold to change or remove the rule. Up to 12 rules are stored per installation. Notifications require permission, a connection to the local backend and a successful Android worker check or manual refresh in Alerts. Android may delay the periodic checks. The worker skips stale and missing observations, timestamps over 20 minutes apart and share prices outside the regular trading session.

## Corporate actions and correlations

The one-year action history lists reported dividends, splits and capital-gain distributions for matched underlying shares. Cash amounts are in USD per share and dividend totals include reported dividend rows only. Tokenholders' entitlements depend on issuer terms. The dates come from the chart feed and may be ex-dates.

The 90-day view compares the [tokenized aggregate price series](https://docs.coingecko.com/reference/rwas-id-market-chart) against BTC, SOL and the matched US share when available. Atlas uses the last available observation per completed UTC day, matches trading dates, and computes Pearson correlation on log returns between the same successive dates. A gap of more than four calendar days is excluded. At least 15 paired returns with nonzero variation are required. The share close and last token observation may occur at different hours. Correlations use prices without a separate reinvestment assumption.
