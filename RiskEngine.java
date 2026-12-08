import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

public final class RiskEngine {
    public static final String BASE_CURRENCY = "USD";
    public static final long BASE_MICROS = 1_000_000L;
    public static final int MAX_POSITIONS = 128;
    public static final int MAX_CURRENCIES = 32;
    public static final long MAX_UNITS = 1_000_000L;
    public static final long MAX_PRICE = 1_000_000_000L;
    public static final long MAX_RATE = 100_000_000L;
    public static final int MAX_SHOCK = 10_000;

    private static final Pattern ASSET = Pattern.compile("[A-Z][A-Z0-9_.-]{0,15}");
    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");

    private RiskEngine() {}

    public record Position(String asset, String currency, long units, long priceMinor) {}

    public record Scenario(
        String id, String label, String description,
        Map<String, Integer> priceShockBps, Map<String, Integer> fxShockBps
    ) {}

    public record Values(
        BigInteger baselineMinor, BigInteger marketOnlyMinor, BigInteger stressedMinor,
        BigInteger marketDeltaMinor, BigInteger currencyDeltaMinor, BigInteger totalDeltaMinor
    ) {
        static Values of(BigInteger baseline, BigInteger market, BigInteger stressed) {
            return new Values(
                baseline, market, stressed, market.subtract(baseline), stressed.subtract(market),
                stressed.subtract(baseline)
            );
        }
    }

    public record PositionResult(
        String asset, String currency, long units, long priceMinor, int priceShockBps, int fxShockBps,
        Values values
    ) {}

    public record Report(String scenario, String baseCurrency, Values totals, List<PositionResult> positions) {}

    public static Report compare(List<Position> positions, Map<String, Long> rates, Scenario scenario) {
        validate(positions, rates, scenario);
        List<PositionResult> rows = new ArrayList<>();
        BigInteger baseline = BigInteger.ZERO;
        BigInteger market = BigInteger.ZERO;
        BigInteger stressed = BigInteger.ZERO;
        for (Position position : positions) {
            int priceBps = scenario.priceShockBps().getOrDefault(position.asset(), 0);
            int fxBps = scenario.fxShockBps().getOrDefault(position.currency(), 0);
            BigDecimal localValue = BigDecimal.valueOf(position.units()).multiply(BigDecimal.valueOf(position.priceMinor()));
            BigDecimal conversion = BigDecimal.valueOf(rates.get(position.currency()), 6);
            BigDecimal start = localValue.multiply(conversion);
            BigDecimal afterPrice = start.multiply(shockFactor(priceBps));
            BigDecimal afterBoth = afterPrice.multiply(shockFactor(fxBps));
            Values values = Values.of(round(start), round(afterPrice), round(afterBoth));
            baseline = baseline.add(values.baselineMinor());
            market = market.add(values.marketOnlyMinor());
            stressed = stressed.add(values.stressedMinor());
            rows.add(new PositionResult(
                position.asset(), position.currency(), position.units(), position.priceMinor(),
                priceBps, fxBps, values
            ));
        }
        return new Report(scenario.id(), BASE_CURRENCY, Values.of(baseline, market, stressed), List.copyOf(rows));
    }

    private static BigDecimal shockFactor(int bps) {
        return BigDecimal.valueOf(10_000L + bps, 4);
    }

    private static BigInteger round(BigDecimal value) {
        return value.setScale(0, RoundingMode.HALF_EVEN).toBigIntegerExact();
    }

    private static void validate(List<Position> positions, Map<String, Long> rates, Scenario scenario) {
        if (positions == null || positions.isEmpty() || positions.size() > MAX_POSITIONS) {
            throw new IllegalArgumentException("Specify 1 to " + MAX_POSITIONS + " positions.");
        }
        if (rates == null || rates.isEmpty() || rates.size() > MAX_CURRENCIES) {
            throw new IllegalArgumentException("Specify 1 to " + MAX_CURRENCIES + " currency rates.");
        }
        if (!Long.valueOf(BASE_MICROS).equals(rates.get(BASE_CURRENCY))) {
            throw new IllegalArgumentException("The USD conversion must be exactly 1000000 micros.");
        }
        for (Map.Entry<String, Long> rate : rates.entrySet()) {
            if (!matches(CURRENCY, rate.getKey()) || rate.getValue() == null || rate.getValue() < 1 || rate.getValue() > MAX_RATE) {
                throw new IllegalArgumentException("Use three-letter uppercase currencies and rates from 1 to " + MAX_RATE + " micros.");
            }
        }
        Set<String> assets = new HashSet<>();
        for (Position position : positions) {
            if (position == null || !matches(ASSET, position.asset())) {
                throw new IllegalArgumentException("Asset IDs use 1 to 16 uppercase letters, digits, dots, hyphens or underscores.");
            }
            if (!assets.add(position.asset())) throw new IllegalArgumentException("Duplicate asset " + position.asset() + ".");
            if (position.currency() == null || !rates.containsKey(position.currency())) {
                throw new IllegalArgumentException("Missing currency rate for " + position.asset() + ".");
            }
            if (position.units() < -MAX_UNITS || position.units() > MAX_UNITS
                || position.priceMinor() < 0 || position.priceMinor() > MAX_PRICE) {
                throw new IllegalArgumentException("Position units or price out of range for " + position.asset() + ".");
            }
        }
        if (scenario == null || scenario.id() == null || scenario.id().isBlank()) {
            throw new IllegalArgumentException("A scenario ID is required.");
        }
        validateShocks(scenario.priceShockBps(), assets::contains, "asset");
        validateShocks(scenario.fxShockBps(), currency -> !BASE_CURRENCY.equals(currency) && rates.containsKey(currency), "non-USD currency");
    }

    private static boolean matches(Pattern pattern, String text) {
        return text != null && pattern.matcher(text).matches();
    }

    private static void validateShocks(Map<String, Integer> shocks, Predicate<String> exists, String kind) {
        if (shocks == null) throw new IllegalArgumentException("A shock map is required for " + kind + ".");
        for (Map.Entry<String, Integer> shock : shocks.entrySet()) {
            if (shock.getKey() == null || !exists.test(shock.getKey())) {
                throw new IllegalArgumentException("Unknown " + kind + " shock target " + shock.getKey() + ".");
            }
            Integer amount = shock.getValue();
            if (amount == null || amount < -MAX_SHOCK || amount > MAX_SHOCK) {
                throw new IllegalArgumentException("Shock must fit between -10000 and 10000 basis points.");
            }
        }
    }
}
