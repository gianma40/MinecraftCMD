import java.io.ByteArrayOutputStream;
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
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public final class LibraryManager {

    public interface Logger {
        void log(String message);
    }

    public static final class Result {
        public final List<File> classpathJars;
        public final File nativesDir;
        public final String javaComponent;
        public final int javaMajorVersion;
        /** Version json GIA' fuso con i parent (inheritsFrom): mainClass, arguments, ecc. */
        public final Map<String, Object> versionJson;

        Result(List<File> classpathJars, File nativesDir, String javaComponent, int javaMajorVersion,
               Map<String, Object> versionJson) {
            this.classpathJars = classpathJars;
            this.nativesDir = nativesDir;
            this.javaComponent = javaComponent;
            this.javaMajorVersion = javaMajorVersion;
            this.versionJson = versionJson;
        }
    }

    private static final String VERSION_MANIFEST_URL =
            "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
    private static final String DEFAULT_LIBRARY_REPO = "https://libraries.minecraft.net/";
    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 30000;

    private final String gameDir;
    private final Logger logger;

    public LibraryManager(String gameDir, Logger logger) {
        this.gameDir = gameDir;
        this.logger = logger;
    }

    public Result resolve(String versionId) throws IOException {
        return resolve(versionId, null, null);
    }

    public Result resolve(String versionId, ProgressListener libProgress, ProgressListener nativeProgress) throws IOException {
        Map<String, Object> versionJson = loadVersionJson(versionId);
        List<Object> libraries = MinimalJson.asList(versionJson.get("libraries"));

        File librariesRoot = new File(gameDir, "libraries");
        File nativesDir = new File(gameDir + File.separator + "natives" + File.separator + versionId);
        cleanDirectory(nativesDir);

        List<File> classpath = new ArrayList<>();
        String osKey = currentOsKey();

        List<Job> libJobs = new ArrayList<>();
        List<Job> nativeJobs = new ArrayList<>();

        for (Object libObj : libraries) {
            Map<String, Object> lib = MinimalJson.asMap(libObj);
            String libName = MinimalJson.asString(lib.get("name"));

            if (!rulesAllow(MinimalJson.asList(lib.get("rules")), osKey)) {
                continue;
            }

            Map<String, Object> downloads = MinimalJson.asMap(lib.get("downloads"));
            Map<String, Object> nativesMap = MinimalJson.asMap(lib.get("natives"));

            if (!nativesMap.isEmpty()) {
                // Native "vecchio stile" (LWJGL2 e precedenti): estratti come
                // file .dll/.so/.dylib, non messi in classpath.
                String classifierKey = MinimalJson.asString(nativesMap.get(osKey));
                if (classifierKey != null) {
                    classifierKey = classifierKey.replace("${arch}", is64Bit() ? "64" : "32");
                    Map<String, Object> classifiers = MinimalJson.asMap(downloads.get("classifiers"));
                    Map<String, Object> nativeArtifact = MinimalJson.asMap(classifiers.get(classifierKey));
                    if (!nativeArtifact.isEmpty()) {
                        nativeJobs.add(new Job(nativeArtifact, libName + ":" + classifierKey,
                                MinimalJson.asMap(lib.get("extract"))));
                    }
                }
                continue;
            }

            // Prima strada: formato "moderno" Mojang con downloads.artifact
            // (usato da tutte le librerie vanilla 1.13+).
            Map<String, Object> artifact = MinimalJson.asMap(downloads.get("artifact"));
            if (!artifact.isEmpty()) {
                libJobs.add(new Job(artifact, libName, null));
                continue;
            }

            // Seconda strada: formato MAVEN semplice (usato da Fabric,
            // Forge, NeoForge e molte librerie di mod loader). La voce ha
            // solo "name" (es. "org.ow2.asm:asm:9.10.1") + "url" (base del
            // repo Maven) + a volte sha1/size direttamente sulla voce. Il
            // path Maven si costruisce da "name": group/artifact/version/
            // artifact-version.jar. Senza questo ramo, tutte le librerie
            // Fabric (incluso fabric-loader stesso, che non ha sha1) vengono
            // scartate silenziosamente e KnotClient non si trova mai.
            String mavenUrl = MinimalJson.asString(lib.get("url"));
            if (mavenUrl != null && libName != null) {
                Map<String, Object> mavenArtifact = buildMavenArtifact(lib, libName, mavenUrl);
                if (mavenArtifact != null) {
                    libJobs.add(new Job(mavenArtifact, libName, null));
                }
                continue;
            }

            // Terza strada: voce con il SOLO "name" (tipico dei profili Forge legacy,
            // <= 1.12.2: launchwrapper, il jar di Forge stesso, ecc.). Il file di solito
            // e' gia' in libraries/ perche' l'ha messo l'installer del loader; se manca,
            // come il launcher ufficiale proviamo il repository Mojang di default.
            if (libName != null) {
                Map<String, Object> plainArtifact = buildMavenArtifact(lib, libName, DEFAULT_LIBRARY_REPO);
                if (plainArtifact != null) {
                    libJobs.add(new Job(plainArtifact, libName, null));
                }
            }
        }

        report(libProgress, 0, libJobs.size(), "");
        int done = 0;
        for (Job job : libJobs) {
            File jarFile = downloadArtifact(librariesRoot, job.artifact, job.label);
            if (jarFile != null) {
                classpath.add(jarFile);
            }
            report(libProgress, ++done, libJobs.size(), job.label);
        }

        report(nativeProgress, 0, nativeJobs.size(), "");
        done = 0;
        for (Job job : nativeJobs) {
            File nativeJar = downloadArtifact(librariesRoot, job.artifact, job.label);
            if (nativeJar != null) {
                extractNatives(nativeJar, nativesDir, job.extractRules);
            }
            report(nativeProgress, ++done, nativeJobs.size(), job.label);
        }

        logger.log("Librerie pronte: " + classpath.size() + " jar in classpath, native in " + nativesDir.getAbsolutePath());

        Map<String, Object> javaVersion = MinimalJson.asMap(versionJson.get("javaVersion"));
        String javaComponent = MinimalJson.asString(javaVersion.get("component"));
        if (javaComponent == null || javaComponent.isEmpty()) javaComponent = "jre-legacy";
        int javaMajor = 8;
        Object majorObj = javaVersion.get("majorVersion");
        if (majorObj != null) {
            try {
                javaMajor = (int) Double.parseDouble(String.valueOf(majorObj));
            } catch (NumberFormatException ignored) {
            }
        }

        return new Result(classpath, nativesDir, javaComponent, javaMajor, versionJson);
    }

    /**
     * Costruisce un "artifact" fittizio nel formato atteso da downloadArtifact
     * partendo da una voce in formato Maven semplice: name="group:artifact:version"
     * + url="https://maven.example.com/". Restituisce null se il nome non e'
     * nel formato Maven standard.
     */
    private Map<String, Object> buildMavenArtifact(Map<String, Object> lib, String name, String baseUrl) {
        String[] parts = name.split(":");
        if (parts.length < 3) return null;

        String group = parts[0];
        String artifactId = parts[1];
        String version = parts[2];
        String classifier = parts.length >= 4 ? parts[3] : null;

        String groupPath = group.replace('.', '/');
        String fileName = artifactId + "-" + version
                + (classifier != null ? "-" + classifier : "") + ".jar";
        String path = groupPath + "/" + artifactId + "/" + version + "/" + fileName;

        if (!baseUrl.endsWith("/")) baseUrl = baseUrl + "/";

        Map<String, Object> artifact = new java.util.LinkedHashMap<>();
        artifact.put("path", path);
        artifact.put("url", baseUrl + path);

        // sha1 puo' essere direttamente sulla voce (Fabric lo mette li' per
        // la maggior parte delle sue librerie) oppure assente (fabric-loader
        // stesso non lo dichiara). In quel caso non verifichiamo l'hash:
        // downloadArtifact gestisce sha1 == null.
        String sha1 = MinimalJson.asString(lib.get("sha1"));
        if (sha1 != null && !sha1.isEmpty()) artifact.put("sha1", sha1);

        return artifact;
    }

    private static void report(ProgressListener listener, int done, int total, String label) {
        if (listener != null) {
            listener.onProgress(done, total, label);
        }
    }

    private static final class Job {
        final Map<String, Object> artifact;
        final String label;
        final Map<String, Object> extractRules;

        Job(Map<String, Object> artifact, String label, Map<String, Object> extractRules) {
            this.artifact = artifact;
            this.label = label;
            this.extractRules = extractRules;
        }
    }

    // ================= VERSION JSON (manifest + cache + inheritsFrom) =================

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
                // Prima le librerie del figlio, poi quelle del parent. Come il launcher
                // ufficiale, una libreria del parent con lo stesso group:artifact[:classifier]
                // di una del figlio viene scartata (il figlio vince): senza questo Forge e
                // NeoForge finirebbero con due versioni dello stesso jar nel classpath.
                List<Object> childLibs = MinimalJson.asList(v);
                java.util.Set<String> childKeys = new java.util.HashSet<>();
                for (Object o : childLibs) {
                    String key = libraryKey(MinimalJson.asMap(o));
                    if (key != null) childKeys.add(key);
                }
                List<Object> combined = new ArrayList<>(childLibs);
                for (Object o : MinimalJson.asList(parent.get("libraries"))) {
                    String key = libraryKey(MinimalJson.asMap(o));
                    if (key == null || !childKeys.contains(key)) combined.add(o);
                }
                merged.put(k, combined);
            } else if ("arguments".equals(k)) {
                // Gli argomenti del figlio si AGGIUNGONO a quelli del parent (non li sostituiscono):
                // il parent porta --username/--gameDir/..., il figlio --launchTarget, -p, ecc.
                Map<String, Object> m = new java.util.LinkedHashMap<>(MinimalJson.asMap(merged.get(k)));
                for (Map.Entry<String, Object> a : MinimalJson.asMap(v).entrySet()) {
                    List<Object> both = new ArrayList<>(MinimalJson.asList(m.get(a.getKey())));
                    both.addAll(MinimalJson.asList(a.getValue()));
                    m.put(a.getKey(), both);
                }
                merged.put(k, m);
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

    /** "group:artifact[:version][:classifier][@ext]" -> "group:artifact[:classifier]" (null se non e' un nome Maven). */
    private static String libraryKey(Map<String, Object> lib) {
        String name = MinimalJson.asString(lib.get("name"));
        if (name == null) return null;
        int at = name.indexOf('@');
        if (at >= 0) name = name.substring(0, at);
        String[] p = name.split(":");
        if (p.length < 2) return null;
        return p[0] + ":" + p[1] + (p.length >= 4 ? ":" + p[3] : "");
    }

    private Map<String, Object> loadVersionJsonRaw(String versionId) throws IOException {
        File flatCache = new File(gameDir + File.separator + "versions" + File.separator + versionId + ".json");
        File subdirCache = new File(gameDir + File.separator + "versions" + File.separator + versionId
                + File.separator + versionId + ".json");
        File cacheFile = flatCache.isFile() ? flatCache : subdirCache;

        if (cacheFile.isFile()) {
            String cached = new String(Files.readAllBytes(cacheFile.toPath()), StandardCharsets.UTF_8);
            logger.log("Uso il file di versione in cache: " + cacheFile.getAbsolutePath());
            return MinimalJson.parseObject(cached);
        }

        String versionJsonUrl = null;
        try {
            logger.log("Scaricamento manifest versioni Mojang...");
            String manifestText = httpGetString(VERSION_MANIFEST_URL);
            Map<String, Object> manifest = MinimalJson.parseObject(manifestText);

            for (Object v : MinimalJson.asList(manifest.get("versions"))) {
                Map<String, Object> entry = MinimalJson.asMap(v);
                if (versionId.equals(MinimalJson.asString(entry.get("id")))) {
                    versionJsonUrl = MinimalJson.asString(entry.get("url"));
                    break;
                }
            }

            if (versionJsonUrl == null) {
                logger.log("ATTENZIONE: versione \"" + versionId + "\" non trovata nel manifest Mojang. "
                        + "Controlla che il nome del file .jar in \"versions\" corrisponda esattamente "
                        + "all'id ufficiale della versione.");
            }
        } catch (IOException e) {
            logger.log("ATTENZIONE: impossibile contattare Mojang per il manifest (" + e.getMessage() + ").");
        }

        if (versionJsonUrl != null) {
            try {
                String versionJsonText = httpGetString(versionJsonUrl);
                File parent = flatCache.getParentFile();
                if (parent != null) parent.mkdirs();
                Files.write(flatCache.toPath(), versionJsonText.getBytes(StandardCharsets.UTF_8));
                return MinimalJson.parseObject(versionJsonText);
            } catch (IOException e) {
                logger.log("ATTENZIONE: download del file di versione fallito (" + e.getMessage() + ").");
            }
        }

        throw new IOException("Nessun file di versione disponibile (ne' online ne' in cache) per \"" + versionId + "\"");
    }

    private boolean rulesAllow(List<Object> rules, String osKey) {
        if (rules.isEmpty()) return true;

        boolean allowed = false;
        for (Object rObj : rules) {
            Map<String, Object> rule = MinimalJson.asMap(rObj);
            boolean isAllowAction = "allow".equals(MinimalJson.asString(rule.get("action")));

            Map<String, Object> osCondition = MinimalJson.asMap(rule.get("os"));
            boolean osMatches = true;
            if (!osCondition.isEmpty()) {
                String name = MinimalJson.asString(osCondition.get("name"));
                if (name != null) {
                    osMatches = name.equals(osKey);
                }
            }

            if (osMatches) {
                allowed = isAllowAction;
            }
        }
        return allowed;
    }

    private String currentOsKey() {
        String os = System.getProperty("os.name").toLowerCase();
        if (os.contains("win")) return "windows";
        if (os.contains("mac") || os.contains("darwin")) return "osx";
        return "linux";
    }

    private boolean is64Bit() {
        return System.getProperty("os.arch").contains("64");
    }

    private File downloadArtifact(File librariesRoot, Map<String, Object> artifact, String label) throws IOException {
        String path = MinimalJson.asString(artifact.get("path"));
        String url = MinimalJson.asString(artifact.get("url"));
        String sha1 = MinimalJson.asString(artifact.get("sha1"));

        if (path == null || url == null) {
            logger.log("Voce libreria incompleta, ignorata: " + label);
            return null;
        }

        File target = new File(librariesRoot, path.replace('/', File.separatorChar));

        // url "" = file GENERATO dall'installer del mod loader (es. il client patchato
        // di Forge): non si scarica, deve gia' esserci.
        if (url.isEmpty()) {
            if (target.isFile()) return target;
            throw new IOException("Manca la libreria " + label + " (" + path + "): "
                    + "viene generata dall'installer del mod loader. Reinstalla il loader.");
        }

        if (target.isFile() && sha1 != null && sha1.equals(computeSha1(target))) {
            return target;
        }
        // Nessun hash da verificare (voci Maven semplici, jar messi dall'installer del loader):
        // un file gia' presente e non vuoto e' buono, i download passano da ".part" quindi sono completi.
        if (sha1 == null && target.isFile() && target.length() > 0) {
            return target;
        }

        logger.log("Scaricamento libreria: " + label);
        File parent = target.getParentFile();
        if (parent != null) parent.mkdirs();

        File tmp = new File(target.getAbsolutePath() + ".part");
        httpDownloadToFile(url, tmp);

        if (sha1 != null) {
            String actual = computeSha1(tmp);
            if (!sha1.equals(actual)) {
                tmp.delete();
                throw new IOException("SHA1 non corrispondente per " + label
                        + " (atteso " + sha1 + ", ottenuto " + actual + ")");
            }
        }

        Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        return target;
    }

    private void extractNatives(File nativeJar, File nativesDir, Map<String, Object> extractRules) throws IOException {
        nativesDir.mkdirs();

        List<String> excludePrefixes = new ArrayList<>();
        for (Object ex : MinimalJson.asList(extractRules.get("exclude"))) {
            String prefix = MinimalJson.asString(ex);
            if (prefix != null) excludePrefixes.add(prefix);
        }

        try (ZipFile zip = new ZipFile(nativeJar)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) continue;

                String name = entry.getName();
                boolean excluded = false;
                for (String prefix : excludePrefixes) {
                    if (name.startsWith(prefix)) {
                        excluded = true;
                        break;
                    }
                }
                if (excluded) continue;

                File outFile = new File(nativesDir, name.substring(name.lastIndexOf('/') + 1));
                try (InputStream in = zip.getInputStream(entry);
                     FileOutputStream out = new FileOutputStream(outFile)) {
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                }
            }
        }
    }

    private void cleanDirectory(File dir) {
        File[] files = dir.listFiles();
        if (files != null) {
            for (File f : files) {
                f.delete();
            }
        }
        dir.mkdirs();
    }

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
             FileOutputStream out = new FileOutputStream(target)) {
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

    private String computeSha1(File file) {
        try (FileInputStream fis = new FileInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] buffer = new byte[8192];
            int read;
            while ((read = fis.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
            byte[] hashBytes = digest.digest();
            StringBuilder sb = new StringBuilder(hashBytes.length * 2);
            for (byte b : hashBytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }
}