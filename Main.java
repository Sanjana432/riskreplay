import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.stream.Collectors;

public final class Main {
    private static final String DEFAULT_SCENARIO = "combined";
    private static final int DEFAULT_PORT = 8205;
    private static final Map<String, Asset> ASSETS = Map.of(
        "/", new Asset("index.html", "text/html; charset=utf-8"),
        "/app.js", new Asset("app.js", "text/javascript; charset=utf-8"),
        "/style.css", new Asset("style.css", "text/css; charset=utf-8")
    );

    private record Asset(String name, String contentType) {}

    private Main() {}

    public static void main(String[] args) {
        try {
            if (args.length == 0) throw new IllegalArgumentException(usage());
            switch (args[0]) {
                case "demo" -> {
                    if (args.length > 2) throw new IllegalArgumentException(usage());
                    String id = args.length == 2 ? args[1] : DEFAULT_SCENARIO;
                    System.out.println(reportJson(sampleReport(id)));
                }
                case "compare" -> {
                    if (args.length != 4) throw new IllegalArgumentException(usage());
                    RiskEngine.Report report = RiskEngine.compare(
                        LedgerTsv.positions(Path.of(args[2])),
                        LedgerTsv.rates(Path.of(args[1])),
                        LedgerTsv.scenario(Path.of(args[3]))
                    );
                    System.out.println(reportJson(report));
                }
                case "serve" -> {
                    if (args.length > 2) throw new IllegalArgumentException(usage());
                    int port = args.length == 2 ? port(args[1]) : DEFAULT_PORT;
                    HttpServer server = startServer(port);
                    Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));
                    System.out.println("RiskReplay is available at http://127.0.0.1:" + server.getAddress().getPort() + "/");
                }
                default -> throw new IllegalArgumentException(usage());
            }
        } catch (IllegalArgumentException | IOException error) {
            System.err.println("RiskReplay: " + error.getMessage());
            System.exit(1);
        }
    }

    private static String usage() {
        return "Usage: Main demo [scenario] | compare RATES.tsv POSITIONS.tsv SHOCKS.tsv | serve [port]";
    }

    private static int port(String text) {
        if (!text.matches("[0-9]{1,5}")) throw new IllegalArgumentException("Choose a port from 1 to 65535.");
        int port = Integer.parseInt(text);
        if (port < 1 || port > 65535) throw new IllegalArgumentException("Choose a port from 1 to 65535.");
        return port;
    }

    private static RiskEngine.Report sampleReport(String id) {
        return RiskEngine.compare(Sample.POSITIONS, Sample.RATES, Sample.scenario(id));
    }

    static HttpServer startServer(int port) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 8);
        server.createContext("/", Main::handle);
        server.start();
        return server;
    }

    private static void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            try {
                route(exchange);
            } catch (IllegalArgumentException error) {
                json(exchange, 400, "{\"error\":" + quote(error.getMessage()) + "}");
            }
        }
    }

    private static void route(HttpExchange exchange) throws IOException {
        if (!exchange.getRequestMethod().equals("GET")) {
            exchange.getResponseHeaders().set("Allow", "GET");
            json(exchange, 405, "{\"error\":\"Only GET is supported.\"}");
            return;
        }
        String path = exchange.getRequestURI().getPath();
        if (path.equals("/api/scenarios")) {
            json(exchange, 200, scenariosJson());
        } else if (path.equals("/api/compare") || path.equals("/api/download")) {
            String query = exchange.getRequestURI().getRawQuery();
            if (query != null && !query.matches("scenario=[a-z-]{1,24}")) {
                throw new IllegalArgumentException("Specify one scenario ID.");
            }
            String id = query == null ? DEFAULT_SCENARIO : query.substring("scenario=".length());
            String report = reportJson(sampleReport(id));
            if (path.equals("/api/download")) {
                exchange.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"riskreplay-" + id + ".json\"");
            }
            json(exchange, 200, report);
        } else if (ASSETS.containsKey(path)) {
            Asset asset = ASSETS.get(path);
            Path location = Path.of("web", asset.name());
            if (!Files.isRegularFile(location)) {
                json(exchange, 404, "{\"error\":\"The static asset was not found.\"}");
            } else {
                send(exchange, 200, Files.readAllBytes(location), asset.contentType());
            }
        } else {
            json(exchange, 404, "{\"error\":\"This route does not exist.\"}");
        }
    }

    private static void json(HttpExchange exchange, int status, String data) throws IOException {
        send(exchange, status, data.getBytes(StandardCharsets.UTF_8), "application/json; charset=utf-8");
    }

    private static void send(HttpExchange exchange, int status, byte[] bytes, String type) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", type);
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.getResponseHeaders().set("Content-Security-Policy", "default-src 'self'; frame-ancestors 'none'; base-uri 'none'");
        exchange.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    private static String scenariosJson() {
        return "{\"baseCurrency\":\"USD\",\"scenarios\":[" + Sample.SCENARIOS.stream()
            .map(scenario -> "{\"id\":" + quote(scenario.id()) + ",\"label\":" + quote(scenario.label())
                + ",\"description\":" + quote(scenario.description()) + "}")
            .collect(Collectors.joining(",")) + "]}";
    }

    private static String reportJson(RiskEngine.Report report) {
        return "{\"scenario\":" + quote(report.scenario()) + ",\"baseCurrency\":" + quote(report.baseCurrency())
            + ",\"totals\":" + valuesJson(report.totals()) + ",\"positions\":["
            + report.positions().stream().map(Main::positionJson).collect(Collectors.joining(",")) + "]}";
    }

    private static String positionJson(RiskEngine.PositionResult row) {
        return "{\"asset\":" + quote(row.asset()) + ",\"currency\":" + quote(row.currency())
            + ",\"units\":" + row.units() + ",\"priceMinor\":" + row.priceMinor() + ",\"priceShockBps\":" + row.priceShockBps()
            + ",\"fxShockBps\":" + row.fxShockBps() + ",\"values\":" + valuesJson(row.values()) + "}";
    }

    private static String valuesJson(RiskEngine.Values values) {
        return "{\"baselineMinor\":" + quote(values.baselineMinor().toString())
            + ",\"marketOnlyMinor\":" + quote(values.marketOnlyMinor().toString())
            + ",\"stressedMinor\":" + quote(values.stressedMinor().toString())
            + ",\"marketDeltaMinor\":" + quote(values.marketDeltaMinor().toString())
            + ",\"currencyDeltaMinor\":" + quote(values.currencyDeltaMinor().toString())
            + ",\"totalDeltaMinor\":" + quote(values.totalDeltaMinor().toString()) + "}";
    }

    private static String quote(String value) {
        StringBuilder escaped = new StringBuilder("\"");
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            switch (character) {
                case '"' -> escaped.append("\\\"");
                case '\\' -> escaped.append("\\\\");
                case '\n' -> escaped.append("\\n");
                case '\r' -> escaped.append("\\r");
                case '\t' -> escaped.append("\\t");
                default -> {
                    if (character < 0x20) escaped.append(String.format("\\u%04x", (int) character));
                    else escaped.append(character);
                }
            }
        }
        return escaped.append('"').toString();
    }
}
