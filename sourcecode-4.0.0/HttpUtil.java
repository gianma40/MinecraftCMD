import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.Map;

/**
 * Piccolo client HTTP condiviso (Modrinth, Mojang, Microsoft, GitHub...).
 * Segue i redirect anche tra http e https, usa timeout e uno User-Agent che ci identifica
 * (Modrinth e GitHub lo richiedono) e restituisce il corpo dell'errore quando il server risponde male.
 */
public final class HttpUtil {

    public static final String USER_AGENT = "MinecraftCMDLauncher/1.0";
    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 60000;
    private static final int MAX_REDIRECTS = 6;

    public static final class HttpError extends IOException {
        public final int code;
        public final String body;

        HttpError(int code, String url, String body) {
            super("HTTP " + code + " su " + url + (body == null || body.isEmpty() ? "" : ": " + shorten(body)));
            this.code = code;
            this.body = body == null ? "" : body;
        }
    }

    public interface Progress {
        void update(long done, long total);
    }

    private HttpUtil() { }

    public static String get(String url) throws IOException {
        return get(url, null);
    }

    public static String get(String url, Map<String, String> headers) throws IOException {
        return request("GET", url, null, null, headers);
    }

    public static String postJson(String url, String json, Map<String, String> headers) throws IOException {
        return request("POST", url, json.getBytes(StandardCharsets.UTF_8), "application/json", headers);
    }

    public static String postForm(String url, Map<String, String> fields) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : fields.entrySet()) {
            if (sb.length() > 0) sb.append('&');
            sb.append(URLEncoder.encode(e.getKey(), "UTF-8")).append('=').append(URLEncoder.encode(e.getValue(), "UTF-8"));
        }
        return request("POST", url, sb.toString().getBytes(StandardCharsets.UTF_8),
                "application/x-www-form-urlencoded", null);
    }

    public static String encode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String request(String method, String url, byte[] body, String contentType,
                                  Map<String, String> headers) throws IOException {
        HttpURLConnection conn = open(method, url, body, contentType, headers);
        try {
            int code = conn.getResponseCode();
            if (code / 100 != 2) {
                throw new HttpError(code, url, readAll(conn.getErrorStream()));
            }
            return readAll(conn.getInputStream());
        } finally {
            conn.disconnect();
        }
    }

    /** Scarica in target (via file .part), verificando lo SHA-1 se indicato. */
    public static void download(String url, File target, String expectedSha1, Progress progress) throws IOException {
        File tmp = new File(target.getAbsolutePath() + ".part");
        if (target.getParentFile() != null) target.getParentFile().mkdirs();
        HttpURLConnection conn = open("GET", url, null, null, null);
        try {
            int code = conn.getResponseCode();
            if (code / 100 != 2) throw new HttpError(code, url, readAll(conn.getErrorStream()));
            long total = conn.getContentLengthLong();
            MessageDigest md = newSha1();
            long done = 0;
            try (InputStream in = conn.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[32768];
                int n;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    md.update(buf, 0, n);
                    done += n;
                    if (progress != null) progress.update(done, total);
                }
            }
            if (expectedSha1 != null && !expectedSha1.isEmpty()
                    && !expectedSha1.equalsIgnoreCase(hex(md.digest()))) {
                tmp.delete();
                throw new IOException("SHA-1 non corrispondente per " + target.getName());
            }
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            tmp.delete();
            throw e;
        } finally {
            conn.disconnect();
        }
    }

    private static HttpURLConnection open(String method, String url, byte[] body, String contentType,
                                          Map<String, String> headers) throws IOException {
        String current = url;
        for (int i = 0; i <= MAX_REDIRECTS; i++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestMethod(method);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept", "application/json, */*");
            Map<String, String> all = new HashMap<>();
            if (headers != null) all.putAll(headers);
            for (Map.Entry<String, String> h : all.entrySet()) conn.setRequestProperty(h.getKey(), h.getValue());
            if (body != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", contentType);
                try (OutputStream out = conn.getOutputStream()) {
                    out.write(body);
                }
            }
            int code = conn.getResponseCode();
            if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null) throw new IOException("Redirect senza Location su " + current);
                current = new URL(new URL(current), loc).toString();
                if (code == 303) { method = "GET"; body = null; }
                continue;
            }
            return conn;
        }
        throw new IOException("Troppi redirect per " + url);
    }

    static String readAll(InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream i = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = i.read(buf)) != -1) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static MessageDigest newSha1() throws IOException {
        try {
            return MessageDigest.getInstance("SHA-1");
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    private static String shorten(String s) {
        s = s.replaceAll("\\s+", " ").trim();
        return s.length() > 200 ? s.substring(0, 200) + "..." : s;
    }
}
