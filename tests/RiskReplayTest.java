import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public final class RiskReplayTest {
    private static final Map<String, Long> RATES = Map.of("USD", 1_000_000L, "EUR", 1_100_000L);
    private static final List<RiskEngine.Position> POSITIONS = List.of(
            new RiskEngine.Position("LONG", "USD", 1, 1),
            new RiskEngine.Position("SHORT", "EUR", -3, 5));

    private static RiskEngine.Scenario scenario(Map<String, Integer> assets, Map<String, Integer> currencies) {
        return new RiskEngine.Scenario("test", "Test", "Test shocks", assets, currencies);
    }

    private static void equal(String check, Object actual, Object expected) {
        if (!expected.equals(actual)) {
            throw new AssertionError(check + ": expected " + expected + ", got " + actual);
        }
    }

    private static void amounts(RiskEngine.Values values, long a, long b, long c) {
        equal("baseline", values.baselineMinor(), BigInteger.valueOf(a));
        equal("market-only", values.marketOnlyMinor(), BigInteger.valueOf(b));
        equal("stressed", values.stressedMinor(), BigInteger.valueOf(c));
        equal("market contribution", values.marketDeltaMinor(), BigInteger.valueOf(b - a));
        equal("currency contribution", values.currencyDeltaMinor(), BigInteger.valueOf(c - b));
        equal("total change", values.totalDeltaMinor(), BigInteger.valueOf(c - a));
        equal("decomposition", values.marketDeltaMinor().add(values.currencyDeltaMinor()), values.totalDeltaMinor());
    }

    private static void mixedScenario() {
        var report = RiskEngine.compare(POSITIONS, RATES,
                scenario(Map.of("LONG", 5_000, "SHORT", -1_000), Map.of("EUR", 1_000)));
        equal("base currency", report.baseCurrency(), "USD");
        var longPosition = report.positions().stream()
                .filter(position -> position.asset().equals("LONG")).findFirst().orElseThrow();
        var shortPosition = report.positions().stream()
                .filter(position -> position.asset().equals("SHORT")).findFirst().orElseThrow();
        amounts(longPosition.values(), 1, 2, 2);
        amounts(shortPosition.values(), -16, -15, -16);
        amounts(report.totals(), -15, -13, -14);
    }

    private static void noShockAndHalfEven() {
        amounts(RiskEngine.compare(POSITIONS, RATES, scenario(Map.of(), Map.of())).totals(), -15, -15, -15);
        var positions = List.of(new RiskEngine.Position("TIE", "USD", -1, 3));
        var report = RiskEngine.compare(positions, RATES, scenario(Map.of("TIE", -5_000), Map.of()));
        amounts(report.totals(), -3, -2, -2);
    }

    private static void rejected(Runnable action) {
        try {
            action.run();
        } catch (IllegalArgumentException expected) {
            return;
        }
        throw new AssertionError("Expected invalid input to be rejected");
    }

    private static void validation() {
        rejected(() -> RiskEngine.compare(POSITIONS, Map.of("USD", 1_000_000L), scenario(Map.of(), Map.of())));
        rejected(() -> RiskEngine.compare(POSITIONS, RATES, scenario(Map.of("MISSING", 100), Map.of())));
        rejected(() -> RiskEngine.compare(POSITIONS, RATES, scenario(Map.of(), Map.of("USD", 10))));
    }

    private static void exactLargeTotals() {
        var positions = new ArrayList<RiskEngine.Position>();
        for (int index = 0; index < 128; index++) {
            positions.add(new RiskEngine.Position("BIG" + index, "EUR", 1_000_000, 1_000_000_000));
        }
        var rates = Map.of("USD", 1_000_000L, "EUR", 100_000_000L);
        var totals = RiskEngine.compare(positions, rates,
                scenario(Map.of("BIG0", 10_000), Map.of("EUR", 10_000))).totals();
        equal("large baseline", totals.baselineMinor(), new BigInteger("12800000000000000000"));
        equal("large stressed value", totals.stressedMinor(), new BigInteger("25800000000000000000"));
        equal("large contributions",
                totals.marketDeltaMinor().add(totals.currencyDeltaMinor()), totals.totalDeltaMinor());
    }

    private static int cli(Path output, Path... files) throws Exception {
        String javaName = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
        Path java = Path.of(System.getProperty("java.home"), "bin", javaName);
        var args = new ArrayList<>(List.of(java.toString(), "--add-modules", "jdk.httpserver",
                "-cp", System.getProperty("java.class.path"), "Main", "compare"));
        for (Path file : files) args.add(file.toString());
        Process process = new ProcessBuilder(args)
                .redirectErrorStream(true)
                .redirectOutput(output.toFile())
                .start();
        if (!process.waitFor(15, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("CLI invocation timed out");
        }
        return process.exitValue();
    }

    private static void cliRoundTrip() throws Exception {
        Path folder = Files.createTempDirectory("riskreplay-");
        Path rates = folder.resolve("rates.tsv");
        Path positions = folder.resolve("positions.tsv");
        Path shocks = folder.resolve("shocks.tsv");
        Path output = folder.resolve("report.txt");
        try {
            Files.writeString(rates, "currency\tbaseMicros\nUSD\t1000000\nEUR\t1100000\n");
            Files.writeString(positions, "asset\tcurrency\tunits\tpriceMinor\nLONG\tUSD\t1\t1\nSHORT\tEUR\t-3\t5\n");
            Files.writeString(shocks, "kind\tid\tbps\nasset\tLONG\t5000\nasset\tSHORT\t-1000\ncurrency\tEUR\t1000\n");
            int status = cli(output, rates, positions, shocks);
            String json = Files.readString(output).replaceAll("\\s", "");
            equal("CLI exit status (" + json + ")", status, 0);
            if (!json.contains("\"stressedMinor\":\"-14\"") || !json.contains("\"totalDeltaMinor\":\"1\"")) {
                throw new AssertionError("CLI report does not contain the expected aggregate values: " + json);
            }

            Files.writeString(shocks, "kind\tid\twrong\nasset\tLONG\t5000\n");
            if (cli(output, rates, positions, shocks) == 0) {
                throw new AssertionError("An invalid TSV header was accepted");
            }
        } finally {
            for (Path file : List.of(rates, positions, shocks, output)) Files.deleteIfExists(file);
            Files.deleteIfExists(folder);
        }
    }

    public static void main(String[] args) throws Exception {
        mixedScenario();
        noShockAndHalfEven();
        validation();
        exactLargeTotals();
        cliRoundTrip();
        System.out.println("5 RiskReplay groups passed.");
    }
}
