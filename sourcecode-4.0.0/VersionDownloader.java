import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.Map;

/**
 * Scarica in gameDir/versions/ il json e il jar client di una versione,
 * con lo stesso layout che LibraryManager/AssetManager si aspettano:
 *   versions/&lt;id&gt;.json
 *   versions/&lt;id&gt;.jar
 *
 * - Il json viene verificato con lo sha1 del manifest v2 (se disponibile).
 * - Il jar e' quello dichiarato in downloads.client del json, verificato
 *   con il suo sha1.
 * - I file si scrivono prima in un .tmp e poi si rinominano, cosi' un
 *   download interrotto non lascia mai un jar a meta' nella lista.
 * - Se jar e json sono gia' presenti e integri non si scarica nulla.
 */
public final class VersionDownloader {

    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 30000;

    private final File versionsDir;
    private final LibraryManager.Logger logger;

    public VersionDownloader(String gameDir, LibraryManager.Logger logger) {
        this.versionsDir = new File(gameDir, "versions");
        this.logger = logger;
    }

    public static boolean isInstalled(String gameDir, String id) {
        return new File(gameDir + File.separator + "versions", id + ".jar").isFile();
    }

    /**
     * @param progress riceve (byteScaricati, byteTotali, id); total puo' essere 0 se il server non dichiara la dimensione.
     */
    public void download(VersionCatalog.Entry entry, ProgressListener progress) throws IOException {
        Files.createDirectories(versionsDir.toPath());

        // ---------- json ----------
        File jsonFile = new File(versionsDir, entry.id + ".json");
        if (!(jsonFile.isFile() && (entry.sha1 == null || entry.sha1.equalsIgnoreCase(sha1(jsonFile))))) {
            logger.log("Scarico " + entry.id + ".json ...");
            File tmp = new File(versionsDir, entry.id + ".json.tmp");
            download(entry.url, tmp, null);
            if (entry.sha1 != null && !entry.sha1.equalsIgnoreCase(sha1(tmp))) {
                tmp.delete();
                throw new IOException("SHA1 del json di " + entry.id + " non corrisponde.");
            }
            move(tmp, jsonFile);
        }

        // ---------- jar ----------
        String text = new String(Files.readAllBytes(jsonFile.toPath()), StandardCharsets.UTF_8);
        Map<String, Object> versionJson = MinimalJson.parseObject(text);
        Map<String, Object> client = MinimalJson.asMap(MinimalJson.asMap(versionJson.get("downloads")).get("client"));
        String jarUrl = MinimalJson.asString(client.get("url"));
        String jarSha1 = MinimalJson.asString(client.get("sha1"));
        if (jarUrl == null) {
            throw new IOException("La versione " + entry.id + " non dichiara un jar client scaricabile.");
        }

        File jarFile = new File(versionsDir, entry.id + ".jar");
        if (jarFile.isFile() && (jarSha1 == null || jarSha1.equalsIgnoreCase(sha1(jarFile)))) {
            logger.log(entry.id + ".jar gia' presente e integro.");
            if (progress != null) progress.onProgress(1, 1, entry.id);
            return;
        }

        logger.log("Scarico " + entry.id + ".jar ...");
        File tmpJar = new File(versionsDir, entry.id + ".jar.tmp");
        download(jarUrl, tmpJar, progress == null ? null : (done, total, label) -> progress.onProgress(done, total, entry.id));
        if (jarSha1 != null && !jarSha1.equalsIgnoreCase(sha1(tmpJar))) {
            tmpJar.delete();
            throw new IOException("SHA1 del jar di " + entry.id + " non corrisponde.");
        }
        move(tmpJar, jarFile);
        logger.log(entry.id + " scaricata.");
    }

    private void download(String url, File target, ProgressListener progress) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setRequestProperty("User-Agent", "MinecraftCMDLauncher/1.0");
        try {
            int code = conn.getResponseCode();
            if (code != 200) {
                throw new IOException("HTTP " + code + " su " + url);
            }
            long total = conn.getContentLengthLong();
            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(target)) {
                byte[] buf = new byte[16384];
                long done = 0;
                int read;
                while ((read = in.read(buf)) != -1) {
                    out.write(buf, 0, read);
                    done += read;
                    if (progress != null) {
                        progress.onProgress((int) Math.min(done, Integer.MAX_VALUE),
                                (int) Math.max(0, Math.min(total, Integer.MAX_VALUE)), "");
                    }
                }
            }
        } catch (IOException e) {
            target.delete();
            throw e;
        } finally {
            conn.disconnect();
        }
    }

    private static void move(File from, File to) throws IOException {
        Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    private static String sha1(File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] buf = new byte[16384];
            int read;
            while ((read = in.read(buf)) != -1) {
                digest.update(buf, 0, read);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : digest.digest()) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }
}
