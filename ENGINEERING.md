# Engineering walkthrough

## Reproduce the comparison

Use the [README setup](README.md) to start the bundled demo and run the checks.

Open the combined price and FX scenario and reconcile the portfolio loss to the per-position components in the JSON export.

## Verify the result

The fixture moves from 2,239,400 cents to 2,033,890 cents. Component attribution must reconcile to the same change used in the dashboard.

## Explain the tradeoff

Stress is based on explicit shocks and valuation inputs. Scenario analysis does not estimate a probability of loss or cover liquidity and execution costs.
