import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/** Controllo e installazione degli aggiornamenti del launcher dalle release di GitHub. */
public final class UpdateChecker {

    public static final class Release {
        public String tag, name, notes, pageUrl, assetName, assetUrl;
    }

    /** Cartelle e file dell'utente che un aggiornamento non deve MAI sovrascrivere. */
    private static final Set<String> PROTECTED = new HashSet<>(Arrays.asList(
            "instances", "versions", "libraries", "assets", "saves", "mods", "mods-disabled", "mods-backup",
            "skins", "resourcepacks", "shaderpacks", "screenshots", "natives", "logs", "crash-reports",
            "installers", "loader-icons", "update-backup", ".java", ".java8", "runtime", "config",
            "profiles.json", "account.json", "launcher_profiles.json", "options.txt", "servers.dat"));

    private final String api;

    public UpdateChecker() {
        this("https://api.github.com");
    }

    public UpdateChecker(String api) {
        this.api = api;
    }

    /** Ultima release del repository (null se repo vuoto o senza release). */
    public Release latest(String repo) throws IOException {
        if (repo == null || repo.isEmpty()) return null;
        Map<String, String> h = new java.util.HashMap<>();
        h.put("Accept", "application/vnd.github+json");
        String json;
        try {
            json = HttpUtil.get(api + "/repos/" + repo + "/releases/latest", h);
        } catch (HttpUtil.HttpError e) {
            if (e.code == 404) return null;   // nessuna release pubblicata
            throw e;
        }
        Map<String, Object> m = MinimalJson.parseObject(json);
        Release r = new Release();
        r.tag = MinimalJson.asString(m.get("tag_name"));
        r.name = MinimalJson.asString(m.get("name"));
        r.notes = MinimalJson.asString(m.get("body"));
        r.pageUrl = MinimalJson.asString(m.get("html_url"));
        for (Object a : MinimalJson.asList(m.get("assets"))) {
            Map<String, Object> am = MinimalJson.asMap(a);
            String n = MinimalJson.asString(am.get("name"));
            if (n != null && n.toLowerCase().endsWith(".zip")) {
                r.assetName = n;
                r.assetUrl = MinimalJson.asString(am.get("browser_download_url"));
                break;
            }
        }
        return r.tag == null ? null : r;
    }

    // ================= CONFRONTO VERSIONI =================

    /** True se "candidate" e' piu' recente di "current" (confronto per blocchi numerici e lettere: 3.1 &lt; 3.1a &lt; 3.2). */
    public static boolean isNewer(String candidate, String current) {
        return compare(candidate, current) > 0;
    }

    static int compare(String a, String b) {
        List<String> ta = tokens(a);
        List<String> tb = tokens(b);
        int n = Math.max(ta.size(), tb.size());
        for (int i = 0; i < n; i++) {
            String x = i < ta.size() ? ta.get(i) : null;
            String y = i < tb.size() ? tb.get(i) : null;
            boolean xn = x != null && Character.isDigit(x.charAt(0));
            boolean yn = y != null && Character.isDigit(y.charAt(0));
            int c;
            if (x == null) c = yn ? (Long.parseLong(y) == 0 ? 0 : -1) : -1;   // 3.1 < 3.1a, ma 3.1 == 3.1.0
            else if (y == null) c = xn ? (Long.parseLong(x) == 0 ? 0 : 1) : 1;
            else if (xn && yn) c = Long.compare(Long.parseLong(x), Long.parseLong(y));
            else if (xn) c = 1;           // un numero batte una lettera nella stessa posizione
            else if (yn) c = -1;
            else c = x.compareToIgnoreCase(y);
            if (c != 0) return c;
        }
        return 0;
    }

    private static List<String> tokens(String v) {
        String s = v == null ? "" : v.trim().replaceFirst("^[vV]", "");
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (char c : s.toCharArray()) {
            if (!Character.isLetterOrDigit(c)) {
                if (cur.length() > 0) { out.add(cur.toString()); cur.setLength(0); }
            } else if (cur.length() > 0 && Character.isDigit(cur.charAt(0)) != Character.isDigit(c)) {
                out.add(cur.toString());
                cur.setLength(0);
                cur.append(c);
            } else {
                cur.append(c);
            }
        }
        if (cur.length() > 0) out.add(cur.toString());
        return out;
    }

    // ================= INSTALLAZIONE =================

    /**
     * Scarica lo zip della release e ne copia i file nella cartella del launcher, salvando in
     * update-backup/ quelli sovrascritti. I dati dell'utente (versioni, mondi, profili, account...) non si toccano.
     * Ritorna il numero di file aggiornati.
     */
    public int install(Release release, File launcherDir, HttpUtil.Progress progress) throws IOException {
        if (release.assetUrl == null) throw new IOException("La release non contiene uno zip scaricabile");
        File zipFile = File.createTempFile("launcher-update", ".zip");
        try {
            HttpUtil.download(release.assetUrl, zipFile, null, progress);
            return extract(zipFile, launcherDir);
        } finally {
            zipFile.delete();
        }
    }

    static int extract(File zipFile, File launcherDir) throws IOException {
        File backup = new File(new File(launcherDir, "update-backup"),
                new java.text.SimpleDateFormat("yyyyMMdd-HHmmss").format(new java.util.Date()));
        int count = 0;
        try (ZipFile zip = new ZipFile(zipFile)) {
            String root = commonRoot(zip);
            Enumeration<? extends ZipEntry> en = zip.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory()) continue;
                String rel = e.getName().replace('\\', '/');
                if (root != null && rel.startsWith(root)) rel = rel.substring(root.length());
                if (rel.isEmpty()) continue;

                String top = rel.contains("/") ? rel.substring(0, rel.indexOf('/')) : rel;
                if (PROTECTED.contains(top)) continue;   // dati dell'utente

                File target = new File(launcherDir, rel.replace('/', File.separatorChar));
                if (!SafeFiles.isInside(launcherDir, target)) {
                    throw new IOException("Percorso non valido nell'aggiornamento: " + e.getName());
                }
                if (target.isFile()) {
                    File b = new File(backup, rel.replace('/', File.separatorChar));
                    b.getParentFile().mkdirs();
                    Files.copy(target.toPath(), b.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
                target.getParentFile().mkdirs();
                try (InputStream in = zip.getInputStream(e)) {
                    Files.copy(in, target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
                count++;
            }
        }
        return count;
    }

    /** Se tutti i file stanno in un'unica cartella radice ("MinecraftCMD-3.2/") la si toglie dai percorsi. */
    private static String commonRoot(ZipFile zip) {
        String root = null;
        Enumeration<? extends ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            String name = en.nextElement().getName().replace('\\', '/');
            int slash = name.indexOf('/');
            if (slash < 0) return null;
            String first = name.substring(0, slash + 1);
            if (first.equals("../") || first.equals("./")) return null;   // non e' una cartella radice vera
            if (root == null) root = first;
            else if (!root.equals(first)) return null;
        }
        return root;
    }
}
