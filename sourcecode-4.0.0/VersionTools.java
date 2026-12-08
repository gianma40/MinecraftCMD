import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;

/** Rimozione e riparazione di una versione installata. */
public final class VersionTools {

    private final String gameDir;
    private final LibraryManager.Logger logger;

    public VersionTools(String gameDir, LibraryManager.Logger logger) {
        this.gameDir = gameDir;
        this.logger = logger;
    }

    // ================= RIMOZIONE =================

    public static final class Plan {
        public final List<File> paths = new ArrayList<>();
        public long bytes;
        /** Altre versioni che dipendono da questa (inheritsFrom): senza di lei non partirebbero piu'. */
        public final List<String> dependents = new ArrayList<>();
    }

    /** Cosa verrebbe cancellato togliendo la versione (librerie e asset sono condivisi e restano). */
    public Plan planRemove(String versionId) {
        Plan plan = new Plan();
        File versions = new File(gameDir, "versions");
        addIfExists(plan, new File(versions, versionId + ".jar"));
        addIfExists(plan, new File(versions, versionId + ".json"));
        addIfExists(plan, new File(versions, versionId));
        addIfExists(plan, new File(new File(gameDir, "natives"), versionId));

        File[] others = versions.listFiles((d, n) -> n.endsWith(".jar"));
        if (others != null) {
            for (File f : others) {
                String other = f.getName().replaceFirst("(?i)\\.jar$", "");
                if (!other.equals(versionId) && versionId.equals(inheritsFrom(other))) plan.dependents.add(other);
            }
        }
        return plan;
    }

    private static void addIfExists(Plan plan, File f) {
        if (f.exists()) {
            plan.paths.add(f);
            plan.bytes += SafeFiles.size(f.toPath());
        }
    }

    public void remove(String versionId) throws IOException {
        for (File f : planRemove(versionId).paths) {
            SafeFiles.deleteRecursive(f.toPath());
            logger.log("Rimosso: " + f.getPath());
        }
    }

    // ================= RIPARAZIONE =================

    /**
     * Ricontrolla la versione: jar vanilla (mancante o illeggibile = riscaricato), librerie, natives e asset.
     * Ritorna le righe del resoconto.
     */
    public List<String> repair(String versionId, ProgressListener libs, ProgressListener natives) throws IOException {
        List<String> report = new ArrayList<>();

        // 1) jar vanilla (la radice della catena inheritsFrom)
        String root = versionId;
        for (int i = 0; i < 5; i++) {
            String parent = inheritsFrom(root);
            if (parent == null) break;
            root = parent;
        }
        repairClientJar(root, report);

        // 2) natives da rifare, librerie e asset
        File nativesDir = new File(new File(gameDir, "natives"), versionId);
        if (nativesDir.exists()) SafeFiles.deleteRecursive(nativesDir.toPath());
        report.add("Natives: ricreate");

        LibraryManager.Result lr = new LibraryManager(gameDir, logger).resolve(versionId, libs, natives);
        report.add("Librerie: " + lr.classpathJars.size() + " file verificati");

        AssetManager.Result ar = new AssetManager(gameDir, logger).resolve(versionId);
        report.add("Asset: indice " + ar.assetIndexId + " verificato");
        return report;
    }

    private void repairClientJar(String root, List<String> report) throws IOException {
        File jar = new File(new File(gameDir, "versions"), root + ".jar");
        Map<String, Object> client = MinimalJson.asMap(MinimalJson.asMap(readJson(root).get("downloads")).get("client"));
        String sha1 = MinimalJson.asString(client.get("sha1"));
        String url = MinimalJson.asString(client.get("url"));

        boolean unreadable = !jar.isFile() || jar.length() == 0;
        if (!unreadable) {
            try (ZipFile ignored = new ZipFile(jar)) {
                // leggibile
            } catch (IOException e) {
                unreadable = true;
            }
        }
        if (unreadable) {
            if (url == null) throw new IOException("Il jar " + root + ".jar manca o e' danneggiato e il json non dice dove scaricarlo.");
            report.add("Jar " + root + ": mancante o danneggiato, riscarico");
            HttpUtil.download(url, jar, sha1, null);
            report.add("Jar " + root + ": riscaricato");
        } else if (sha1 != null && !sha1.equalsIgnoreCase(SafeFiles.sha1(jar))) {
            // Un jar leggibile ma diverso dall'originale e' di solito una modifica voluta (es. META-INF rimosso):
            // non lo sostituiamo, lo diciamo soltanto.
            report.add("Jar " + root + ": differisce dall'originale Mojang (modificato?), lasciato com'e'");
        } else {
            report.add("Jar " + root + ": ok");
        }
    }

    // ================= JSON delle versioni =================

    private String inheritsFrom(String id) {
        try {
            return MinimalJson.asString(readJson(id).get("inheritsFrom"));
        } catch (IOException e) {
            return null;
        }
    }

    private Map<String, Object> readJson(String id) throws IOException {
        File versions = new File(gameDir, "versions");
        File flat = new File(versions, id + ".json");
        File nested = new File(new File(versions, id), id + ".json");
        File f = flat.isFile() ? flat : nested;
        if (!f.isFile()) throw new IOException("Manca il json della versione " + id);
        return MinimalJson.parseObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
    }
}
