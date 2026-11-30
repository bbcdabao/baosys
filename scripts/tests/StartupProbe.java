import java.nio.file.Files;
import java.nio.file.Path;
import java.util.StringJoiner;

/**
 * A bounded, port-free application for testing the launchers with real JVMs.
 */
public class StartupProbe {
    public static void main(String[] args) throws Exception {
        String name = Path.of(StartupProbe.class.getProtectionDomain().getCodeSource()
            .getLocation().toURI()).getFileName().toString();
        var report = new StringJoiner(",", "{", "}");
        report.add("\"pid\":" + ProcessHandle.current().pid());
        report.add("\"cwd\":" + quote(Path.of("").toAbsolutePath().toString()));
        for (String variable : new String[] { "JWT_JWK_SET_LOCATION", "DEFAULT_ADMIN_ENABLED",
            "DEFAULT_ADMIN_USERNAME", "DEFAULT_ADMIN_PASSWORD", "LOGGING_FILE_NAME",
            "LOGGING_FILE_PATH", "LOG_PATH" }) {
            report.add(quote(variable) + ":" + quote(System.getenv(variable)));
        }
        Files.writeString(Path.of(name + ".json"), report.toString());

        if (name.endsWith("-web.jar") || "true".equals(System.getenv("PROBE_HOLD"))) {
            Thread.sleep(30_000);
            System.exit(91);
        }
        String peer = System.getenv("PROBE_PEER");
        if (peer != null) {
            for (int i = 0; i < 100 && !Files.exists(Path.of(peer + ".json")); i++) {
                Thread.sleep(100);
            }
            if (!Files.exists(Path.of(peer + ".json"))) System.exit(92);
        }
        System.exit(Integer.parseInt(System.getenv().getOrDefault("PROBE_EXIT", "23")));
    }

    private static String quote(String value) {
        return value == null ? "null" : "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"")
            .replace("\r", "\\r").replace("\n", "\\n") + "\"";
    }
}
