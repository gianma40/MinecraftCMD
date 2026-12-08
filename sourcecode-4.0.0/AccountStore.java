import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Dati dell'account Microsoft in account.json: Client ID dell'app Azure, e dopo il login nome,
 * UUID e refresh token. Il refresh token e' una credenziale: il file viene reso leggibile solo
 * dall'utente dove il sistema lo permette (Linux/macOS); su Windows vale la protezione del profilo utente.
 */
public final class AccountStore {
    private final File file;
    public String clientId = "";
    public String name = "";
    public String uuid = "";
    public String refreshToken = "";

    public AccountStore(File file) {
        this.file = file;
        try {
            if (file.isFile()) {
                Map<String, Object> m = MinimalJson.parseObject(
                        new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
                clientId = orEmpty(MinimalJson.asString(m.get("clientId")));
                name = orEmpty(MinimalJson.asString(m.get("name")));
                uuid = orEmpty(MinimalJson.asString(m.get("uuid")));
                refreshToken = orEmpty(MinimalJson.asString(m.get("refreshToken")));
            }
        } catch (Exception ignored) {
            // file rovinato: si riparte da zero
        }
    }

    public boolean isLoggedIn() {
        return !refreshToken.isEmpty() && !name.isEmpty();
    }

    public void setSession(MicrosoftAuth.Session s) {
        name = s.name;
        uuid = s.uuid;
        refreshToken = s.refreshToken == null ? "" : s.refreshToken;
    }

    public void logout() {
        name = "";
        uuid = "";
        refreshToken = "";
    }

    public void save() throws IOException {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("clientId", clientId);
        m.put("name", name);
        m.put("uuid", uuid);
        m.put("refreshToken", refreshToken);
        File tmp = new File(file.getAbsolutePath() + ".tmp");
        Files.write(tmp.toPath(), JsonOut.stringify(m).getBytes(StandardCharsets.UTF_8));
        try {
            Files.setPosixFilePermissions(tmp.toPath(), java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
        } catch (Exception ignored) {
            // file system senza permessi POSIX (Windows)
        }
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    private static String orEmpty(String s) { return s == null ? "" : s; }
}
