import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/**
 * Preferenze persistenti del launcher: versioni preferite, modalita' di
 * ordinamento, versione di default. Include anche l'ordinamento della lista
 * versioni e la lettura (con cache) della releaseTime dai version json.
 * Sostituisce la gestione prefs sparsa dentro MinecraftCMDLauncherGUI.
 */
public final class LauncherPrefs {

    public enum SortMode {
        NAME_ASC("Nome (A-Z)", "Name (A-Z)"),
        NAME_DESC("Nome (Z-A)", "Name (Z-A)"),
        DATE_ASC("Data (vecchie prima)", "Date (oldest first)"),
        DATE_DESC("Data (recenti prima)", "Date (newest first)"),
        FAVORITES_FIRST("Preferite prima", "Favorites first");

        public final String labelIt;
        public final String labelEn;

        SortMode(String labelIt, String labelEn) {
            this.labelIt = labelIt;
            this.labelEn = labelEn;
        }

        public static SortMode fromName(String s) {
            if (s == null) return NAME_ASC;
            try { return valueOf(s); } catch (IllegalArgumentException e) { return NAME_ASC; }
        }
    }

    private final File file;
    private final Properties props = new Properties();
    private final Set<String> favorites = new LinkedHashSet<>();
    private final File versionsDir;
    private final Map<String, String> releaseTimeCache = new HashMap<>();

    public LauncherPrefs(File file, File versionsDir) {
        this.file = file;
        this.versionsDir = versionsDir;
        load();
    }

    private void load() {
        if (!file.isFile()) return;
        try (FileInputStream in = new FileInputStream(file)) {
            props.load(in);
        } catch (IOException ignored) {
            return;
        }
        String favs = props.getProperty("favoriteVersions", "");
        for (String id : favs.split(",")) {
            String t = id.trim();
            if (!t.isEmpty()) favorites.add(t);
        }
    }

    public void save() {
        props.setProperty("favoriteVersions", String.join(",", favorites));
        try (FileOutputStream out = new FileOutputStream(file)) {
            props.store(out, "MinecraftCMD Launcher - preferenze");
        } catch (IOException ignored) {
            // non fatale
        }
    }

    // ---- preferiti ----
    public boolean isFavorite(String versionId) { return favorites.contains(versionId); }

    public void toggleFavorite(String versionId) {
        if (versionId == null) return;
        if (!favorites.remove(versionId)) favorites.add(versionId);
        save();
    }

    public Set<String> getFavorites() { return new LinkedHashSet<>(favorites); }

    // ---- sort ----
    public SortMode getSortMode() {
        return SortMode.fromName(props.getProperty("versionSortMode"));
    }

    public void setSortMode(SortMode mode) {
        props.setProperty("versionSortMode", mode.name());
        save();
    }

    // ---- default version ----
    public String getDefaultVersion() { return props.getProperty("defaultVersion"); }

    public void setDefaultVersion(String id) {
        if (id == null) props.remove("defaultVersion");
        else props.setProperty("defaultVersion", id);
        save();
    }

    // ---- releaseTime (con cache) ----
    /**
     * Data di rilascio dal version json. Il parametro e' il nome come appare nella
     * lista (es. "1.21.1.jar" oppure "1.21.1-fabric-0.16.jar"): prima il ".jar" non
     * veniva tolto, quindi il json non si trovava mai e tutte le date risultavano
     * vuote (ordinamento per data inutile). Cerca sia versions/<id>.json sia
     * versions/<id>/<id>.json (dove Fabric salva il suo profilo) e, se un profilo
     * non ha la data, usa quella della versione parent (inheritsFrom).
     */
    public String getReleaseTime(String versionId) {
        String id = versionId == null ? "" : versionId.replaceFirst("(?i)\\.jar$", "");
        String cached = releaseTimeCache.get(id);
        if (cached != null) return cached;
        String result = readReleaseTime(id, 0);
        releaseTimeCache.put(id, result);
        return result;
    }

    private String readReleaseTime(String id, int depth) {
        if (id == null || id.isEmpty() || depth > 3) return "";
        File json = new File(versionsDir, id + ".json");
        if (!json.isFile()) json = new File(new File(versionsDir, id), id + ".json");
        if (!json.isFile()) return "";
        try {
            String text = new String(Files.readAllBytes(json.toPath()), StandardCharsets.UTF_8);
            Map<String, Object> obj = MinimalJson.parseObject(text);
            String t = MinimalJson.asString(obj.get("releaseTime"));
            if (t != null && !t.isEmpty()) return t;
            return readReleaseTime(MinimalJson.asString(obj.get("inheritsFrom")), depth + 1);
        } catch (Exception ignored) {
            return "";
        }
    }

    public void invalidateReleaseTimes() { releaseTimeCache.clear(); }

    // ---- ordinamento ----
    public List<String> sortVersions(List<String> ids) {
        SortMode mode = getSortMode();
        List<String> result = new ArrayList<>(ids);
        Comparator<String> byName = String.CASE_INSENSITIVE_ORDER;
        Comparator<String> byDate = Comparator.comparing(this::getReleaseTime).thenComparing(byName);

        if (mode == SortMode.FAVORITES_FIRST) {
            result.sort((a, b) -> {
                boolean fa = favorites.contains(a);
                boolean fb = favorites.contains(b);
                if (fa != fb) return fa ? -1 : 1;
                return byName.compare(a, b);
            });
            return result;
        }

        Comparator<String> cmp;
        switch (mode) {
            case NAME_DESC:  cmp = byName.reversed();  break;
            case DATE_ASC:   cmp = byDate;             break;
            case DATE_DESC:  cmp = byDate.reversed();  break;
            case NAME_ASC:
            default:         cmp = byName;             break;
        }
        result.sort(cmp);
        return result;
    }

    // ---- pass-through per compatibilita' con la vecchia GUI ----
    public String get(String key, String def) { return props.getProperty(key, def); }
    public void set(String key, String value) {
        if (value != null) props.setProperty(key, value);
        else props.remove(key);
        save();
    }
}