# RiskReplay

RiskReplay answers a portfolio review question. Given one hypothetical set of price shocks, what is the total change in a portfolio's value, and which positions contributed to it?

The demo uses fictional positions and user-selected changes in basis points. It evaluates a single scenario at a time and reports each position's effect in the same currency. Each result is conditional on the selected scenario. [Basel Committee context on stress testing](https://www.bis.org/committees/bcbs/basel-consolidated-guidelines/module/rma/30)

## Run the workbench

Use JDK 21. From the project directory, compile with the built-in HTTP module and start the local server.

~~~sh
javac --add-modules jdk.httpserver -d out Main.java RiskEngine.java Sample.java LedgerTsv.java
java --add-modules jdk.httpserver -cp out Main serve
~~~

Open [the local workbench](http://127.0.0.1:8205/). Choose a scenario and inspect the contribution of each position. A price drop reduces a positive position's value and can increase the value of a short position. The currency contribution shows the additional change after applying the FX shock.

~~~sh
java --add-modules jdk.httpserver -cp out Main demo equity-drop
java --add-modules jdk.httpserver -cp out Main demo currency-move
java --add-modules jdk.httpserver -cp out Main demo combined
~~~

## Compare a local portfolio

Save the three blocks below as UTF-8 tab-separated files. Amounts and position sizes use whole numbers.

`rates.tsv`

~~~text
currency	baseMicros
USD	1000000
EUR	1100000
~~~

`positions.tsv`

~~~text
asset	currency	units	priceMinor
LONG	USD	1	1
SHORT	EUR	-3	5
~~~

`shocks.tsv`

~~~text
kind	id	bps
asset	LONG	5000
asset	SHORT	-1000
currency	EUR	1000
~~~

~~~sh
java --add-modules jdk.httpserver -cp out Main compare rates.tsv positions.tsv shocks.tsv
~~~

`baseMicros` gives the base-currency value of one unit of the quoted currency in millionths. In this example, one euro equals 1.1 US dollars. The base currency is USD at 1,000,000 micros. The signed unit count represents a long or short position. `priceMinor` is the price per unit in a common cent-equivalent scale of 100 minor units per currency unit. One basis point is 0.01%, so 5,000 basis points represents a 50% increase. Omitted shocks use zero.

Each file supports up to 128 KiB. The portfolio can contain 128 positions, 32 FX rates, and 160 shock rows. Bounds are ±1,000,000 units, 0 to 1,000,000,000 minor units for each price, 1 to 100,000,000 micros for each exchange rate, and ±10,000 basis points for each shock.

## Read the decomposition

The engine computes three base-currency values for every position. The baseline uses its original price and exchange rate. The market-only value applies the asset shock at the original rate. The stressed value applies both the asset and currency shocks. It rounds each value to a whole minor unit with half-even rounding, then sums the position values.

Subtract the baseline from the market-only value to get the market contribution. Subtract the market-only value from the stressed value to get the currency contribution. These changes add exactly to the total scenario change. This valuation sequence assigns the interaction between price and FX changes to the currency contribution. The JSON report uses decimal strings for minor-unit values.

For the two positions above, the portfolio's rounded baseline is −15 minor units. The market-only value is −13 and the stressed value is −14. A market contribution of +2 and a currency contribution of −1 reconcile to a total change of +1.

The workbench binds to loopback. The preset report is also available through the local API.

| Route | Result |
|---|---|
| `GET /api/scenarios` | Scenario IDs, labels, and descriptions |
| `GET /api/compare?scenario=combined` | Portfolio totals and position contributions |
| `GET /api/download?scenario=combined` | The same report as a JSON attachment |

## Checks

~~~sh
javac --add-modules jdk.httpserver -d out Main.java RiskEngine.java Sample.java LedgerTsv.java tests/RiskReplayTest.java
java --add-modules jdk.httpserver -cp out RiskReplayTest
node --check web/app.js
~~~

The Java tests check signed positions, half-even rounding, exact attribution, totals beyond signed 64-bit range, the zero-shock case, and TSV validation through the CLI. CI also calls the workbench over loopback.

[Engineering walkthrough](ENGINEERING.md) covers a reproducible comparison, the expected evidence, and the model boundary.
