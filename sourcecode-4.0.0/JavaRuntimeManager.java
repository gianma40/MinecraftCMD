import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Scarica e usa il Java "giusto" per ogni versione di Minecraft, esattamente
 * come fa il launcher ufficiale: ogni version json dichiara un
 * "javaVersion" ({"component": "java-runtime-gamma", "majorVersion": 17});
 * le versioni vecchie (infdev, alpha, beta, fino alla 1.16 circa) non lo
 * dichiarano e il launcher ufficiale usa per loro "jre-legacy" (Java 8).
 * E' per questo che sul launcher ufficiale girano tutte le versioni anche se
 * sul PC hai solo un Java recentissimo: lui non usa quello del PC.
 *
 * I runtime vengono presi dal catalogo ufficiale Mojang e salvati in
 *   &lt;gameDir&gt;/runtime/&lt;component&gt;/
 * Dopo il primo download vengono riusati senza toccare la rete.
 */
public final class JavaRuntimeManager {

    private static final String DEFAULT_INDEX_URL =
            "https://launchermeta.mojang.com/v1/products/java-runtime/"
                    + "2ec0cc96c44e5a76b9c8b7c39df7210883d12871/all.json";
    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 30000;
    private static final int DOWNLOAD_THREADS = 8;
    private static final String MARKER_NAME = ".installed";

    private final String gameDir;
    private final LibraryManager.Logger logger;
    private final String indexUrl;

    public JavaRuntimeManager(String gameDir, LibraryManager.Logger logger) {
        this(gameDir, logger, DEFAULT_INDEX_URL);
    }

    /** Costruttore per i test: permette di puntare a un catalogo diverso da quello Mojang. */
    JavaRuntimeManager(String gameDir, LibraryManager.Logger logger, String indexUrl) {
        this.gameDir = gameDir;
        this.logger = logger;
        this.indexUrl = indexUrl;
    }

    /**
     * Restituisce l'eseguibile java del runtime richiesto, scaricandolo se
     * manca. L'avanzamento e' in KB (done/total), perche' alcuni file del
     * runtime sono molto grandi e contare i file darebbe una barra a scatti.
     * Con total == 0 il runtime era gia' installato.
     */
    public File resolve(String component, ProgressListener progress) throws IOException {
        File root = new File(gameDir + File.separator + "runtime" + File.separator + component);
        File marker = new File(root, MARKER_NAME);

        File cached = findJavaExecutable(root);
        if (marker.isFile() && cached != null) {
            report(progress, 0, 0, "");
            return cached;
        }

        String platform = platformKey();
        logger.log("Java \"" + component + "\" non presente: scarico il runtime ufficiale Mojang (" + platform + ")...");

        Map<String, Object> index = MinimalJson.parseObject(httpGetString(indexUrl));
        List<Object> builds = MinimalJson.asList(MinimalJson.asMap(index.get(platform)).get(component));
        if (builds.isEmpty()) {
            throw new IOException("Mojang non offre il runtime \"" + component + "\" per la piattaforma " + platform);
        }

        Map<String, Object> manifestInfo = MinimalJson.asMap(MinimalJson.asMap(builds.get(0)).get("manifest"));
        String manifestUrl = MinimalJson.asString(manifestInfo.get("url"));
        String manifestSha1 = MinimalJson.asString(manifestInfo.get("sha1"));
        if (manifestUrl == null) {
            throw new IOException("Catalogo runtime Mojang incompleto per \"" + component + "\"");
        }

        Map<String, Object> manifest = MinimalJson.parseObject(httpGetString(manifestUrl));
        Map<String, Object> files = MinimalJson.asMap(manifest.get("files"));

        root.mkdirs();
        String rootCanonical = root.getCanonicalPath() + File.separator;

        List<FileJob> jobs = new ArrayList<>();
        List<String[]> links = new ArrayList<>();
        long totalBytes = 0;

        for (Map.Entry<String, Object> e : files.entrySet()) {
            String relPath = e.getKey();
            Map<String, Object> f = MinimalJson.asMap(e.getValue());
            String type = MinimalJson.asString(f.get("type"));

            File target = new File(root, relPath.replace('/', File.separatorChar));
            if (!target.getCanonicalPath().startsWith(rootCanonical)) {
                throw new IOException("Percorso sospetto nel manifest del runtime: " + relPath);
            }

            if ("directory".equals(type)) {
                target.mkdirs();
            } else if ("link".equals(type)) {
                String linkTarget = MinimalJson.asString(f.get("target"));
                if (linkTarget != null) links.add(new String[]{relPath, linkTarget});
            } else if ("file".equals(type)) {
                Map<String, Object> raw = MinimalJson.asMap(MinimalJson.asMap(f.get("downloads")).get("raw"));
                String url = MinimalJson.asString(raw.get("url"));
                if (url == null) continue;
                FileJob job = new FileJob(
                        target,
                        url,
                        MinimalJson.asString(raw.get("sha1")),
                        toLong(raw.get("size")),
                        "true".equalsIgnoreCase(String.valueOf(f.get("executable"))));
                jobs.add(job);
                totalBytes += Math.max(0, job.size);
            }
        }

        final long total = totalBytes;
        Tracker tracker = new Tracker(progress, total);
        report(progress, 0, kb(total), "");
        downloadAll(jobs, tracker);
        tracker.finish();

        if (!isWindows()) {
            for (String[] link : links) {
                try {
                    File linkFile = new File(root, link[0].replace('/', File.separatorChar));
                    File parent = linkFile.getParentFile();
                    if (parent != null) parent.mkdirs();
                    Files.deleteIfExists(linkFile.toPath());
                    Files.createSymbolicLink(linkFile.toPath(), Paths.get(link[1]));
                } catch (Exception ex) {
                    logger.log("ATTENZIONE: collegamento del runtime non creato (" + link[0] + "): " + ex.getMessage());
                }
            }
        }

        File exe = findJavaExecutable(root);
        if (exe == null) {
            throw new IOException("Runtime \"" + component + "\" scaricato ma eseguibile java non trovato in " + root);
        }
        exe.setExecutable(true, false);

        Files.write(marker.toPath(), (manifestSha1 == null ? "ok" : manifestSha1).getBytes(StandardCharsets.UTF_8));
        logger.log("Runtime Java pronto: " + exe.getAbsolutePath());
        return exe;
    }

    // ================= download parallelo =================

    private void downloadAll(List<FileJob> jobs, Tracker tracker) throws IOException {
        ExecutorService pool = Executors.newFixedThreadPool(DOWNLOAD_THREADS, r -> {
            Thread t = new Thread(r, "java-runtime-download");
            t.setDaemon(true);
            return t;
        });
        try {
            List<Future<Void>> futures = new ArrayList<>();
            for (FileJob job : jobs) {
                futures.add(pool.submit((Callable<Void>) () -> {
                    downloadOne(job, tracker);
                    return null;
                }));
            }
            for (Future<Void> f : futures) {
                f.get();
            }
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException) throw (IOException) cause;
            throw new IOException(String.valueOf(cause), cause);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Download del runtime Java interrotto");
        } finally {
            pool.shutdownNow();
        }
    }

    private void downloadOne(FileJob job, Tracker tracker) throws IOException {
        File target = job.target;

        // Gia' presente e integro (ripresa di un download interrotto): non lo riscarico.
        if (target.isFile() && target.length() == job.size && job.sha1 != null
                && job.sha1.equalsIgnoreCase(sha1Of(target))) {
            tracker.add(job.size);
            if (job.executable) target.setExecutable(true, false);
            return;
        }

        File parent = target.getParentFile();
        if (parent != null) parent.mkdirs();
        File tmp = new File(target.getAbsolutePath() + ".part");

        MessageDigest digest = newSha1();
        HttpURLConnection conn = openConnection(job.url);
        try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
            byte[] buf = new byte[32 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
                digest.update(buf, 0, n);
                tracker.add(n);
            }
        } catch (IOException e) {
            tmp.delete();
            throw e;
        } finally {
            conn.disconnect();
        }

        if (job.sha1 != null && !job.sha1.equalsIgnoreCase(hex(digest.digest()))) {
            tmp.delete();
            throw new IOException("SHA1 non corrispondente per " + target.getName() + " (runtime Java)");
        }

        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        if (job.executable) target.setExecutable(true, false);
    }

    private static final class FileJob {
        final File target;
        final String url;
        final String sha1;
        final long size;
        final boolean executable;

        FileJob(File target, String url, String sha1, long size, boolean executable) {
            this.target = target;
            this.url = url;
            this.sha1 = sha1;
            this.size = size;
            this.executable = executable;
        }
    }

    /** Conta i byte scaricati dai vari thread e avvisa il listener al massimo ~10 volte al secondo. */
    private static final class Tracker {
        private final ProgressListener listener;
        private final long total;
        private final AtomicLong done = new AtomicLong();
        private long lastReport = 0;

        Tracker(ProgressListener listener, long total) {
            this.listener = listener;
            this.total = total;
        }

        void add(long bytes) {
            long d = done.addAndGet(bytes);
            long now = System.currentTimeMillis();
            boolean due;
            synchronized (this) {
                due = now - lastReport >= 100;
                if (due) lastReport = now;
            }
            if (due) report(listener, kb(Math.min(d, total)), kb(total), "");
        }

        void finish() {
            report(listener, kb(total), kb(total), "");
        }
    }

    // ================= piattaforma / percorsi =================

    private static boolean isWindows() {
        return System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win");
    }

    /** Chiave della piattaforma nel catalogo runtime Mojang. */
    static String platformKey() {
        String os = System.getProperty("os.name").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch").toLowerCase(Locale.ROOT);
        boolean arm = arch.contains("aarch64") || arch.contains("arm64");
        boolean is64 = arch.contains("64");

        if (os.contains("win")) {
            if (arm) return "windows-arm64";
            return is64 ? "windows-x64" : "windows-x86";
        }
        if (os.contains("mac") || os.contains("darwin")) {
            return arm ? "mac-os-arm64" : "mac-os";
        }
        return is64 ? "linux" : "linux-i386";
    }

    private static File findJavaExecutable(File root) {
        String exe = isWindows() ? "java.exe" : "java";
        String[] candidates = {
                "bin/" + exe,
                "jre.bundle/Contents/Home/bin/" + exe,
                "Contents/Home/bin/" + exe,
        };
        for (String c : candidates) {
            File f = new File(root, c.replace('/', File.separatorChar));
            if (f.isFile()) return f;
        }
        return null;
    }

    // ================= utilita' =================

    private static void report(ProgressListener l, int done, int total, String label) {
        if (l != null) l.onProgress(done, total, label);
    }

    private static int kb(long bytes) {
        return (int) Math.min(Integer.MAX_VALUE, bytes / 1024);
    }

    private static long toLong(Object o) {
        if (o instanceof Number) return ((Number) o).longValue();
        try {
            return (long) Double.parseDouble(String.valueOf(o));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static MessageDigest newSha1() throws IOException {
        try {
            return MessageDigest.getInstance("SHA-1");
        } catch (Exception e) {
            throw new IOException("SHA-1 non disponibile", e);
        }
    }

    private static String sha1Of(File f) throws IOException {
        MessageDigest digest = newSha1();
        try (InputStream in = Files.newInputStream(f.toPath())) {
            byte[] buf = new byte[32 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) digest.update(buf, 0, n);
        }
        return hex(digest.digest());
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static HttpURLConnection openConnection(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setRequestProperty("User-Agent", "MinecraftCMDLauncher");
        int code = conn.getResponseCode();
        if (code < 200 || code >= 300) {
            conn.disconnect();
            throw new IOException("HTTP " + code + " per " + url);
        }
        return conn;
    }

    private static String httpGetString(String url) throws IOException {
        HttpURLConnection conn = openConnection(url);
        try (InputStream in = conn.getInputStream(); ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
            byte[] data = new byte[8192];
            int n;
            while ((n = in.read(data)) != -1) buffer.write(data, 0, n);
            return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            conn.disconnect();
        }
    }
}
