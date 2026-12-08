import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class LedgerTsv {
    private static final int MAX_BYTES = 128 * 1024;

    private LedgerTsv() {}

    public static Map<String, Long> rates(Path path) throws IOException {
        Map<String, Long> rates = new LinkedHashMap<>();
        for (String[] row : table(path, "currency\tbaseMicros", 2, RiskEngine.MAX_CURRENCIES)) {
            Long prior = rates.putIfAbsent(row[0], number(row[1], "baseMicros"));
            if (prior != null) throw new IllegalArgumentException("Duplicate currency " + row[0] + ".");
        }
        return rates;
    }

    public static List<RiskEngine.Position> positions(Path path) throws IOException {
        List<RiskEngine.Position> positions = new ArrayList<>();
        for (String[] row : table(path, "asset\tcurrency\tunits\tpriceMinor", 4, RiskEngine.MAX_POSITIONS)) {
            positions.add(new RiskEngine.Position(row[0], row[1], number(row[2], "units"), number(row[3], "priceMinor")));
        }
        return positions;
    }

    public static RiskEngine.Scenario scenario(Path path) throws IOException {
        Map<String, Integer> price = new LinkedHashMap<>();
        Map<String, Integer> fx = new LinkedHashMap<>();
        int maxShocks = RiskEngine.MAX_POSITIONS + RiskEngine.MAX_CURRENCIES;
        for (String[] row : table(path, "kind\tid\tbps", 3, maxShocks)) {
            Map<String, Integer> map = switch (row[0]) {
                case "asset" -> price;
                case "currency" -> fx;
                default -> throw new IllegalArgumentException("Shock kind must be asset or currency.");
            };
            long bps = number(row[2], "bps");
            if (bps < -RiskEngine.MAX_SHOCK || bps > RiskEngine.MAX_SHOCK) {
                throw new IllegalArgumentException("Shock must fit between -10000 and 10000 basis points.");
            }
            if (map.putIfAbsent(row[1], (int) bps) != null) {
                throw new IllegalArgumentException("Duplicate " + row[0] + " shock " + row[1] + ".");
            }
        }
        return new RiskEngine.Scenario("custom", "Custom scenario", "Shocks read from a local TSV.", price, fx);
    }

    private static List<String[]> table(Path path, String header, int columns, int maxRows) throws IOException {
        if (!Files.isRegularFile(path)) throw new IllegalArgumentException("Choose a regular TSV file: " + path.getFileName() + ".");
        byte[] contents;
        try (InputStream input = Files.newInputStream(path)) {
            contents = input.readNBytes(MAX_BYTES + 1);
        }
        if (contents.length > MAX_BYTES) throw new IllegalArgumentException("A TSV file must fit within 128 KiB.");
        String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(contents)).toString();
        if (text.startsWith("\uFEFF")) text = text.substring(1);
        List<String> lines = text.lines().toList();
        if (lines.isEmpty() || !lines.getFirst().equals(header)) {
            throw new IllegalArgumentException("Invalid TSV header in " + path.getFileName() + ". Expected " + header.replace("\t", ", ") + ".");
        }
        List<String[]> rows = new ArrayList<>();
        for (int index = 1; index < lines.size(); index++) {
            String line = lines.get(index);
            if (line.isBlank()) continue;
            String[] row = line.split("\t", -1);
            if (row.length != columns) {
                throw new IllegalArgumentException("Wrong column count in " + path.getFileName() + " at line " + (index + 1) + ".");
            }
            if (rows.size() == maxRows) {
                throw new IllegalArgumentException("Too many data rows in " + path.getFileName() + ".");
            }
            rows.add(row);
        }
        return rows;
    }

    private static long number(String value, String field) {
        try {
            if (!value.matches("-?[0-9]{1,19}")) throw new NumberFormatException();
            return Long.parseLong(value);
        } catch (NumberFormatException error) {
            throw new IllegalArgumentException(field + " must be a whole decimal number.");
        }
    }
}
