import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public final class AssetManager {

    public static final class Result {
        public final File assetsDir;
        public final String assetIndexId;

        Result(File assetsDir, String assetIndexId) {
            this.assetsDir = assetsDir;
            this.assetIndexId = assetIndexId;
        }
    }

    private static final String VERSION_MANIFEST_URL =
            "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
    private static final String RESOURCES_BASE_URL = "https://resources.download.minecraft.net/";
    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 30000;
    private static final int PARALLEL_DOWNLOADS = 8;
    private static final int PROGRESS_LOG_INTERVAL = 25;

    private final String gameDir;
    private final LibraryManager.Logger logger;

    public AssetManager(String gameDir, LibraryManager.Logger logger) {
        this.gameDir = gameDir;
        this.logger = logger;
    }

    public Result resolve(String versionId) throws IOException {
        Map<String, Object> versionJson = loadVersionJson(versionId);
        Map<String, Object> assetIndexNode = MinimalJson.asMap(versionJson.get("assetIndex"));

        File assetsDir = new File(gameDir, "assets");
        assetsDir.mkdirs();

        if (assetIndexNode.isEmpty()) {
            logger.log("ATTENZIONE: nessun \"assetIndex\" nel file di versione di \"" + versionId
                    + "\", impossibile scaricare gli asset automaticamente (versione troppo vecchia o "
                    + "manifest incompleto). Il gioco potrebbe partire senza suoni/texture.");
            return new Result(assetsDir, versionId);
        }

        String assetIndexId = MinimalJson.asString(assetIndexNode.get("id"));
        String indexUrl = MinimalJson.asString(assetIndexNode.get("url"));
        String indexSha1 = MinimalJson.asString(assetIndexNode.get("sha1"));

        Map<String, Object> assetIndexJson = loadAssetIndex(assetsDir, assetIndexId, indexUrl, indexSha1);
        Map<String, Object> objects = MinimalJson.asMap(assetIndexJson.get("objects"));

        boolean mapToResources = Boolean.TRUE.equals(assetIndexJson.get("map_to_resources"));
        boolean virtualAssets = Boolean.TRUE.equals(assetIndexJson.get("virtual")) || mapToResources;

        downloadObjects(assetsDir, objects, assetIndexId, virtualAssets);

        return new Result(assetsDir, assetIndexId);
    }

    // ================= ASSET INDEX (indexes/<id>.json) =================

    private Map<String, Object> loadAssetIndex(File assetsDir, String assetIndexId, String url, String sha1)
            throws IOException {
        File indexesDir = new File(assetsDir, "indexes");
        indexesDir.mkdirs();
        File indexFile = new File(indexesDir, assetIndexId + ".json");

        if (indexFile.isFile() && sha1 != null && sha1.equals(computeSha1(indexFile))) {
            logger.log("Asset index \"" + assetIndexId + "\" gia' presente e integro.");
            return MinimalJson.parseObject(readFile(indexFile));
        }

        if (url == null) {
            if (indexFile.isFile()) {
                logger.log("ATTENZIONE: nessun URL per l'asset index \"" + assetIndexId
                        + "\", uso la copia in cache (non verificata).");
                return MinimalJson.parseObject(readFile(indexFile));
            }
            throw new IOException("Nessun asset index disponibile per \"" + assetIndexId + "\"");
        }

        logger.log("Scaricamento asset index: " + assetIndexId);
        String text = httpGetString(url);

        if (sha1 != null) {
            String actual = sha1Of(text.getBytes(StandardCharsets.UTF_8));
            if (!sha1.equals(actual)) {
                throw new IOException("SHA1 non corrispondente per l'asset index \"" + assetIndexId
                        + "\" (atteso " + sha1 + ", ottenuto " + actual + ")");
            }
        }

        Files.write(indexFile.toPath(), text.getBytes(StandardCharsets.UTF_8));
        return MinimalJson.parseObject(text);
    }

    // ================= OGGETTI (objects/<hh>/<hash>) =================

    private void downloadObjects(File assetsDir, Map<String, Object> objects, String assetIndexId,
                                  boolean virtualAssets) throws IOException {
        File objectsDir = new File(assetsDir, "objects");
        objectsDir.mkdirs();

        File virtualDir = virtualAssets ? new File(new File(assetsDir, "virtual"), assetIndexId) : null;
        if (virtualDir != null) virtualDir.mkdirs();

        int total = objects.size();
        logger.log("Verifica/scaricamento di " + total + " asset (texture, suoni, lingue...)...");

        AtomicInteger done = new AtomicInteger(0);
        AtomicInteger downloaded = new AtomicInteger(0);
        AtomicInteger failed = new AtomicInteger(0);

        ExecutorService pool = Executors.newFixedThreadPool(PARALLEL_DOWNLOADS);
        List<Future<?>> futures = new java.util.ArrayList<>(total);

        for (Map.Entry<String, Object> entry : objects.entrySet()) {
            String resourceName = entry.getKey();
            Map<String, Object> obj = MinimalJson.asMap(entry.getValue());
            String hash = MinimalJson.asString(obj.get("hash"));
            if (hash == null || hash.length() < 2) {
                done.incrementAndGet();
                continue;
            }

            Callable<Void> task = () -> {
                try {
                    File target = downloadObject(objectsDir, hash);
                    if (target != null) {
                        downloaded.incrementAndGet();
                        if (virtualDir != null) {
                            linkIntoVirtual(target, virtualDir, resourceName);
                        }
                    }
                } catch (IOException e) {
                    failed.incrementAndGet();
                    logger.log("ATTENZIONE: asset non scaricato (" + resourceName + "): " + e.getMessage());
                }

                int n = done.incrementAndGet();
                if (n % PROGRESS_LOG_INTERVAL == 0 || n == total) {
                    logger.log("Asset: " + n + "/" + total);
                }
                return null;
            };

            futures.add(pool.submit(task));
        }

        pool.shutdown();
        try {
            for (Future<?> f : futures) {
                f.get();
            }
        } catch (Exception e) {
            throw new IOException("Download degli asset interrotto: " + e.getMessage(), e);
        } finally {
            try {
                pool.awaitTermination(1, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }

        logger.log("Asset pronti: " + downloaded.get() + " scaricati ora, " + (total - downloaded.get() - failed.get())
                + " gia' presenti" + (failed.get() > 0 ? ", " + failed.get() + " falliti" : "") + ".");

        if (failed.get() > 0) {
            logger.log("ATTENZIONE: " + failed.get() + " asset non scaricati (vedi sopra). Il gioco potrebbe "
                    + "mancare di alcuni suoni/texture ma dovrebbe comunque avviarsi.");
        }
    }

    private File downloadObject(File objectsDir, String hash) throws IOException {
        String prefix = hash.substring(0, 2);
        File dir = new File(objectsDir, prefix);
        File target = new File(dir, hash);

        if (target.isFile() && hash.equals(computeSha1(target))) {
            return target;
        }

        dir.mkdirs();
        String url = RESOURCES_BASE_URL + prefix + "/" + hash;

        File tmp = new File(target.getAbsolutePath() + "." + Thread.currentThread().getId() + ".part");
        httpDownloadToFile(url, tmp);

        String actual = computeSha1(tmp);
        if (!hash.equals(actual)) {
            tmp.delete();
            throw new IOException("SHA1 non corrispondente (atteso " + hash + ", ottenuto " + actual + ")");
        }

        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        return target;
    }

    private void linkIntoVirtual(File source, File virtualDir, String resourceName) throws IOException {
        File dest = new File(virtualDir, resourceName.replace('/', File.separatorChar));
        if (dest.isFile()) return;

        File parent = dest.getParentFile();
        if (parent != null) parent.mkdirs();

        Path src = source.toPath();
        Path dst = dest.toPath();
        try {
            Files.createLink(dst, src);
        } catch (IOException | UnsupportedOperationException e) {
            Files.copy(src, dst, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    // ================= VERSION JSON (riusa la cache di LibraryManager) =================

    /**
     * Legge il version json per l'asset index. Rispetto alla versione
     * precedente:
     *  - cerca il json sia in versions/&lt;id&gt;.json sia in
     *    versions/&lt;id&gt;/&lt;id&gt;.json (quest'ultimo e' dove FabricInstaller
     *    salva i profili Fabric);
     *  - applica "inheritsFrom" ricorsivamente: il profilo Fabric NON ha
     *    un suo assetIndex (ce l'ha il parent vanilla "26.2"), senza il
     *    merge non troveremmo niente da scaricare;
     *  - se non c'e' in locale, scarica dal manifest come prima.
     */
    private Map<String, Object> loadVersionJson(String versionId) throws IOException {
        return applyInheritance(loadVersionJsonRaw(versionId));
    }

    private Map<String, Object> applyInheritance(Map<String, Object> json) throws IOException {
        String parentId = MinimalJson.asString(json.get("inheritsFrom"));
        if (parentId == null) return json;

        Map<String, Object> parent = applyInheritance(loadVersionJsonRaw(parentId));

        Map<String, Object> merged = new java.util.LinkedHashMap<>(parent);
        for (Map.Entry<String, Object> e : json.entrySet()) {
            String k = e.getKey();
            Object v = e.getValue();
            if ("libraries".equals(k)) {
                java.util.List<Object> combined = new java.util.ArrayList<>(MinimalJson.asList(v));
                combined.addAll(MinimalJson.asList(parent.get("libraries")));
                merged.put(k, combined);
            } else if (v instanceof Map && merged.get(k) instanceof Map) {
                Map<String, Object> m = new java.util.LinkedHashMap<>(MinimalJson.asMap(merged.get(k)));
                m.putAll(MinimalJson.asMap(v));
                merged.put(k, m);
            } else {
                merged.put(k, v);
            }
        }
        merged.remove("inheritsFrom");
        return merged;
    }

    private Map<String, Object> loadVersionJsonRaw(String versionId) throws IOException {
        File flatCache = new File(gameDir + File.separator + "versions" + File.separator + versionId + ".json");
        File subdirCache = new File(gameDir + File.separator + "versions" + File.separator + versionId
                + File.separator + versionId + ".json");
        File cacheFile = flatCache.isFile() ? flatCache : subdirCache;

        if (cacheFile.isFile()) {
            try {
                return MinimalJson.parseObject(readFile(cacheFile));
            } catch (Exception ignored) {
                // file in cache corrotto: ricadiamo sul download completo sotto
            }
        }

        String versionJsonUrl = null;
        try {
            String manifestText = httpGetString(VERSION_MANIFEST_URL);
            Map<String, Object> manifest = MinimalJson.parseObject(manifestText);
            for (Object v : MinimalJson.asList(manifest.get("versions"))) {
                Map<String, Object> entry = MinimalJson.asMap(v);
                if (versionId.equals(MinimalJson.asString(entry.get("id")))) {
                    versionJsonUrl = MinimalJson.asString(entry.get("url"));
                    break;
                }
            }
        } catch (IOException e) {
            if (flatCache.isFile()) {
                return MinimalJson.parseObject(readFile(flatCache));
            }
            throw e;
        }

        if (versionJsonUrl == null) {
            throw new IOException("Versione \"" + versionId + "\" non trovata nel manifest Mojang.");
        }

        String versionJsonText = httpGetString(versionJsonUrl);
        File parent = flatCache.getParentFile();
        if (parent != null) parent.mkdirs();
        Files.write(flatCache.toPath(), versionJsonText.getBytes(StandardCharsets.UTF_8));
        return MinimalJson.parseObject(versionJsonText);
    }

    private String readFile(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    // ================= HTTP =================

    private String httpGetString(String url) throws IOException {
        HttpURLConnection conn = openConnection(url);
        try (InputStream in = conn.getInputStream();
             ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
            byte[] data = new byte[8192];
            int read;
            while ((read = in.read(data)) != -1) {
                buffer.write(data, 0, read);
            }
            return buffer.toString("UTF-8");
        } finally {
            conn.disconnect();
        }
    }

    private void httpDownloadToFile(String url, File target) throws IOException {
        HttpURLConnection conn = openConnection(url);
        try (InputStream in = conn.getInputStream();
             java.io.FileOutputStream out = new java.io.FileOutputStream(target)) {
            byte[] data = new byte[8192];
            int read;
            while ((read = in.read(data)) != -1) {
                out.write(data, 0, read);
            }
        } finally {
            conn.disconnect();
        }
    }

    private HttpURLConnection openConnection(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setRequestProperty("User-Agent", "MinecraftCMDLauncher/1.0");
        int code = conn.getResponseCode();
        if (code != 200) {
            conn.disconnect();
            throw new IOException("HTTP " + code + " su " + url);
        }
        return conn;
    }

    // ================= HASH =================

    private String computeSha1(File file) {
        try (FileInputStream fis = new FileInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = fis.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
            return toHex(digest.digest());
        } catch (Exception e) {
            return null;
        }
    }

    private String sha1Of(byte[] data) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            return toHex(digest.digest(data));
        } catch (Exception e) {
            return null;
        }
    }

    private String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }
}