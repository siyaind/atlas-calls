# Atlas Calls home screen widgets

Atlas includes seven resizable Android home screen widgets. Each placement has independent settings, its own refresh job and a private snapshot on that installation. The Android widget picker opens configuration. In Atlas, open Today → Home screen widgets to add a widget on supported launchers or edit a pinned instance. When Android pins a widget without opening configuration, tap Choose settings.

## What appears

| Widget | Source and behavior |
| --- | --- |
| Watchlist news | Choose one listed coin, a watchlist or portfolio holdings. Reads up to five distinct listed coins and eight stories per coin from CoinGecko on the updated server. Normalizes repeated titles and links, orders by publication time and filters to 6, 12, 24 or 48 hours. The 24h price change is independent of the news. A headline opens the publisher. |
| Near my levels | Pick one asset, portfolio holdings, active price alerts or a watchlist. Compares up to six distinct assets to the closest of a personal alert, support or resistance. Distance uses the difference from the price level divided by that level. Choose the chart period and how close a price must be. A row opens the token analysis. |
| Wallet moves | Pick a single tracked address or the four latest tracked addresses. Reads up to ten recent swaps per address. USD amounts are hidden by default. A row opens recent trades for the selected network and wallet. Swaps may have several legs. Token addresses stand in for missing symbols. Transfers, realized profit and new positions cannot be inferred from this sample. |
| Portfolio value | Shows saved wallet balances and manual holdings. A connected wallet needs to be saved to appear here. USD values are hidden by default. Incomplete price coverage leaves the previous snapshot marked stale. Tap the total to open Portfolio or a symbol to research it. |
| Next event | Reads the US Bureau of Labor Statistics schedule and Federal Reserve meeting calendar directly. Times use the phone's time zone and show the event date and time. Optional Tokenomist coverage shows upcoming cliff unlocks returned by the provider. Stock earnings use the selected RWA's Finnhub calendar and retain US trading dates. |
| Futures watch | Choose a listed asset and a funding venue or top venues. Shows reported perpetual rates, open interest and change over 1h and 24h when supplied. Settlement intervals vary across venues. Tap a row to open Perps. |
| New matches | Save a coins or pools Megafilter screen per widget. Choose a scan depth of 20, 60 or 100 ranked results. Optional funding direction and 24h open-interest direction apply to the scanned coin pages. The first successful scan and each saved configuration establish a baseline. Later scans label newly observed entries for up to one hour while present. Moving into the selected pages also counts as new. |

Tap the title for the saved snapshot, the sliders for settings, or the circular arrow to refresh. Android decides when scheduled work runs. Available intervals are 15, 30, 60 and 180 minutes. Results reflect the last completed check. The widget can miss events between samples. A failed refresh retains the last successful snapshot and marks it stale. Removing a widget cancels its scheduled refresh and removes its local data. Hiding amounts still leaves wallet nicknames, abbreviations and trading pairs visible on the home screen.

## Deployment and verification

Use the matching backend revision. The public pulse and perpetual routes accept a widget request without loading the private database. Wallet queries remain device-scoped. The new wallet response contains transaction identity, input and output tokens and amounts. The Megafilter response confirms that optional derivatives conditions were applied. Old servers may omit token pairs, mix guides into headlines or lack unlocks. Signal screens reject responses without confirmation.

CoinGecko access is required for market data. Set optional TOKENOMIST_API_KEY for unlocks and FINNHUB_API_KEY for stock earnings in the server environment. Never put provider keys in the APK. The macro calendar can work independently. See the [BLS schedule](https://www.bls.gov/schedule/), [Federal Reserve calendar](https://www.federalreserve.gov/monetarypolicy/fomccalendars.htm) and [Tokenomist endpoint](https://docs.tokenomist.ai/api-documents/upcoming-unlock-events/v5).

Run the Node test suite and Android debug unit tests. On a dedicated emulator, the Android instrumentation suite checks provider registration. The optional widgetHost argument runs a binding and rendering test with a temporary host. Grant widget binding only for that isolated test, then revoke it. The widgetLive argument exercises the debug server and the calendar sources using real data. These checks do not request wallet signatures or submit trades.
