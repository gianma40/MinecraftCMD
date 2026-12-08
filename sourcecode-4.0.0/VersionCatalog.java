import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Legge i due manifest ufficiali di Mojang e ne ricava una lista di versioni
 * scaricabili, divisa per categoria (pre-classic, classic, indev, infdev,
 * alpha, beta, release, snapshot, altro).
 *
 * I DUE MANIFEST:
 *   - version_manifest.json     (launchermeta.mojang.com)  id, type, url, time, releaseTime
 *   - version_manifest_v2.json  (piston-meta.mojang.com)   come sopra + sha1 del json di versione
 * Li uniamo per id: il v2 ha la precedenza (perche' porta lo sha1 con cui
 * verifichiamo il json scaricato), il v1 serve a coprire eventuali id che
 * mancassero nel v2. Se uno dei due non e' raggiungibile si usa l'altro; se
 * nessuno dei due risponde si ricade sull'ultima copia salvata su disco
 * (gameDir/manifests/), cosi' la lista funziona anche offline.
 *
 * La categoria NON si legge dal campo "type" (che per tutto il vecchio
 * materiale dice solo old_alpha / old_beta) ma dal prefisso dell'id:
 *   rd-, mc-  -> Pre-classic     c0.   -> Classic     in-  -> Indev
 *   inf-      -> Infdev          a1.   -> Alpha       b1.  -> Beta
 *   type=release -> Release      type=snapshot -> Snapshot
 */
public final class VersionCatalog {

    public enum Category {
        PRE_CLASSIC("Pre-classic", "Pre-classic"),
        CLASSIC("Classic", "Classic"),
        INDEV("Indev", "Indev"),
        INFDEV("Infdev", "Infdev"),
        ALPHA("Alpha", "Alpha"),
        BETA("Beta", "Beta"),
        RELEASE("Release", "Release"),
        SNAPSHOT("Snapshot", "Snapshot"),
        OTHER("Altro", "Other");

        public final String labelIt;
        public final String labelEn;

        Category(String labelIt, String labelEn) {
            this.labelIt = labelIt;
            this.labelEn = labelEn;
        }

        /** Le categorie storiche si leggono dalla piu' vecchia alla piu' nuova; release/snapshot dalla piu' recente. */
        public boolean newestFirst() {
            return this == RELEASE || this == SNAPSHOT || this == OTHER;
        }
    }

    public static final class Entry {
        public final String id;
        public final String type;
        public final String url;
        /** sha1 del json di versione (solo dal manifest v2), puo' essere null. */
        public final String sha1;
        public final String releaseTime;
        public final Category category;

        Entry(String id, String type, String url, String sha1, String releaseTime) {
            this.id = id;
            this.type = type;
            this.url = url;
            this.sha1 = sha1;
            this.releaseTime = releaseTime == null ? "" : releaseTime;
            this.category = classify(id, type);
        }

        @Override
        public String toString() {
            return id;
        }
    }

    public static final String MANIFEST_V1_URL = "https://launchermeta.mojang.com/mc/game/version_manifest.json";
    public static final String MANIFEST_V2_URL = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";

    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 30000;

    private final File cacheDir;

    public VersionCatalog(String gameDir) {
        this.cacheDir = new File(gameDir, "manifests");
    }

    /** Scarica (o legge dalla cache) i manifest e restituisce le versioni raggruppate per categoria, gia' ordinate. */
    public Map<Category, List<Entry>> load(LibraryManager.Logger logger) throws IOException {
        Map<String, Entry> merged = new LinkedHashMap<>();

        // v2 per primo: ha la precedenza (sha1 disponibile).
        boolean gotV2 = readInto(merged, MANIFEST_V2_URL, "version_manifest_v2.json", logger);
        boolean gotV1 = readInto(merged, MANIFEST_V1_URL, "version_manifest.json", logger);

        if (!gotV1 && !gotV2) {
            throw new IOException("Impossibile leggere i manifest (ne' dalla rete ne' dalla cache locale).");
        }

        Map<Category, List<Entry>> result = new EnumMap<>(Category.class);
        for (Category c : Category.values()) {
            result.put(c, new ArrayList<>());
        }
        for (Entry e : merged.values()) {
            result.get(e.category).add(e);
        }
        for (Map.Entry<Category, List<Entry>> me : result.entrySet()) {
            Comparator<Entry> byDate = Comparator.comparing((Entry e) -> e.releaseTime).thenComparing(e -> e.id);
            Collections.sort(me.getValue(), me.getKey().newestFirst() ? byDate.reversed() : byDate);
        }
        return result;
    }

    private boolean readInto(Map<String, Entry> merged, String url, String cacheName, LibraryManager.Logger logger) {
        String text;
        try {
            text = httpGetString(url);
            try {
                Files.createDirectories(cacheDir.toPath());
                Files.write(new File(cacheDir, cacheName).toPath(), text.getBytes(StandardCharsets.UTF_8));
            } catch (IOException ignored) {
                // la cache e' solo un di piu'
            }
        } catch (IOException e) {
            File cached = new File(cacheDir, cacheName);
            if (!cached.isFile()) {
                if (logger != null) logger.log("Manifest non disponibile (" + cacheName + "): " + e.getMessage());
                return false;
            }
            try {
                text = new String(Files.readAllBytes(cached.toPath()), StandardCharsets.UTF_8);
                if (logger != null) logger.log("Rete non disponibile, uso la copia salvata di " + cacheName);
            } catch (IOException e2) {
                return false;
            }
        }

        try {
            Map<String, Object> manifest = MinimalJson.parseObject(text);
            for (Object o : MinimalJson.asList(manifest.get("versions"))) {
                Map<String, Object> v = MinimalJson.asMap(o);
                String id = MinimalJson.asString(v.get("id"));
                String vUrl = MinimalJson.asString(v.get("url"));
                if (id == null || vUrl == null || merged.containsKey(id)) continue;
                merged.put(id, new Entry(id,
                        MinimalJson.asString(v.get("type")),
                        vUrl,
                        MinimalJson.asString(v.get("sha1")),
                        MinimalJson.asString(v.get("releaseTime"))));
            }
            return true;
        } catch (RuntimeException e) {
            if (logger != null) logger.log("Manifest non valido (" + cacheName + "): " + e.getMessage());
            return false;
        }
    }

    static Category classify(String id, String type) {
        String s = id.toLowerCase();
        if (s.startsWith("rd-") || s.startsWith("mc-")) return Category.PRE_CLASSIC;
        if (s.startsWith("c0.")) return Category.CLASSIC;
        if (s.startsWith("inf-")) return Category.INFDEV;
        if (s.startsWith("in-")) return Category.INDEV;
        if (s.startsWith("a1.") || s.startsWith("a0.")) return Category.ALPHA;
        if (s.startsWith("b1.")) return Category.BETA;
        if ("release".equals(type)) return Category.RELEASE;
        if ("snapshot".equals(type)) return Category.SNAPSHOT;
        if ("old_alpha".equals(type)) return Category.ALPHA;
        if ("old_beta".equals(type)) return Category.BETA;
        return Category.OTHER;
    }

    private static String httpGetString(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setRequestProperty("User-Agent", "MinecraftCMDLauncher/1.0");
        try {
            int code = conn.getResponseCode();
            if (code != 200) {
                throw new IOException("HTTP " + code + " su " + url);
            }
            try (InputStream in = conn.getInputStream();
                 ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
                byte[] data = new byte[8192];
                int read;
                while ((read = in.read(data)) != -1) {
                    buffer.write(data, 0, read);
                }
                return buffer.toString("UTF-8");
            }
        } finally {
            conn.disconnect();
        }
    }
}
