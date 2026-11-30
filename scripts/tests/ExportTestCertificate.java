import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.Base64;

/**
 * Exports the temporary keytool certificate for the Nginx integration fixture.
 */
class ExportTestCertificate {
    public static void main(String[] args) throws Exception {
        var directory = Path.of(args[0]);
        var password = "proxy-test".toCharArray();
        var store = KeyStore.getInstance("PKCS12");
        try (var input = Files.newInputStream(directory.resolve("tls.p12"))) {
            store.load(input, password);
        }
        write(directory.resolve("cert.pem"), "CERTIFICATE", store.getCertificate("test").getEncoded());
        write(directory.resolve("key.pem"), "PRIVATE KEY", store.getKey("test", password).getEncoded());
    }

    private static void write(Path path, String type, byte[] bytes) throws Exception {
        var body = Base64.getMimeEncoder(64, new byte[]{'\n'}).encodeToString(bytes);
        Files.writeString(path, "-----BEGIN " + type + "-----\n" + body + "\n-----END " + type + "-----\n");
    }
}
