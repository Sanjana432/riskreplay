import java.util.List;
import java.util.Map;

public final class Sample {
    private Sample() {}

    public static final Map<String, Long> RATES = Map.of(
        "USD", 1_000_000L, "EUR", 1_100_000L, "CAD", 740_000L, "GBP", 1_250_000L
    );
    public static final List<RiskEngine.Position> POSITIONS = List.of(
        new RiskEngine.Position("NORTH_TECH", "USD", 100, 10_000),
        new RiskEngine.Position("EURO_GRID", "EUR", 80, 12_500),
        new RiskEngine.Position("MAPLE_PORT", "CAD", 150, 5_400),
        new RiskEngine.Position("HARBOR_FUND", "GBP", -40, 9_200)
    );

    private static final Map<String, Integer> EQUITY = Map.of(
        "NORTH_TECH", -1_250, "EURO_GRID", -900, "MAPLE_PORT", -700, "HARBOR_FUND", -1_600
    );
    private static final Map<String, Integer> FX = Map.of("EUR", -500, "CAD", 350, "GBP", -450);
    public static final List<RiskEngine.Scenario> SCENARIOS = List.of(
        new RiskEngine.Scenario(
            "equity-drop", "Equity decline", "Reprice each position while holding the currency rates fixed.",
            EQUITY, Map.of()
        ),
        new RiskEngine.Scenario(
            "currency-move", "Currency moves", "Change the euro, Canadian dollar and pound conversion rates at original local prices.",
            Map.of(), FX
        ),
        new RiskEngine.Scenario(
            "combined", "Combined stress", "Apply both sets of shocks, including the currency effect on the repriced portfolio.",
            EQUITY, FX
        )
    );

    public static RiskEngine.Scenario scenario(String id) {
        return SCENARIOS.stream().filter(scenario -> scenario.id().equals(id)).findFirst()
            .orElseThrow(() -> new IllegalArgumentException("Choose a listed scenario."));
    }
}
