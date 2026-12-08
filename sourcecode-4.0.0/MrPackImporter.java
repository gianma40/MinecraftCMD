import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Importa un modpack in formato Modrinth (.mrpack): installa la versione di Minecraft e il loader
 * richiesti, crea un'istanza dedicata (instances/&lt;nome&gt;) con le mod scaricate e copia le cartelle
 * overrides/ e client-overrides/ del pacchetto.
 */
public final class MrPackImporter {

    public static final class PackFile {
        public String path, sha1, sha512;
        public List<String> downloads = new ArrayList<>();
        public boolean clientUnsupported;
    }

    public static final class Pack {
        public String name = "Modpack", versionId = "", summary = "";
        public String minecraft;
        /** fabric-loader, quilt-loader, forge, neoforge, oppure null (solo vanilla). */
        public String loaderKey, loaderVersion;
        public final List<PackFile> files = new ArrayList<>();
    }

    public static final class Result {
        public String profileName, versionJar, instanceName;
    }

    /** Host da cui la specifica .mrpack consente di scaricare i file. */
    private static final List<String> ALLOWED_HOSTS = Arrays.asList(
            "cdn.modrinth.com", "github.com", "raw.githubusercontent.com", "gitlab.com");

    private final String gameDir;
    private final LibraryManager.Logger logger;
    private final ModLoaderInstaller loaderInstaller;
    private final ModLoaderInstaller.JavaProvider javaProvider;

    public MrPackImporter(String gameDir, LibraryManager.Logger logger, ModLoaderInstaller loaderInstaller,
                          ModLoaderInstaller.JavaProvider javaProvider) {
        this.gameDir = gameDir;
        this.logger = logger;
        this.loaderInstaller = loaderInstaller;
        this.javaProvider = javaProvider;
    }

    // ================= LETTURA =================

    public static Pack read(File mrpack) throws IOException {
        try (ZipFile zip = new ZipFile(mrpack)) {
            ZipEntry e = zip.getEntry("modrinth.index.json");
            if (e == null) throw new IOException("Non e' un modpack Modrinth (manca modrinth.index.json)");
            Map<String, Object> root;
            try (InputStream in = zip.getInputStream(e)) {
                root = MinimalJson.parseObject(new String(readAll(in), StandardCharsets.UTF_8));
            }
            if (!"minecraft".equals(MinimalJson.asString(root.get("game")))) {
                throw new IOException("Il modpack non e' per Minecraft");
            }
            Pack p = new Pack();
            String name = MinimalJson.asString(root.get("name"));
            if (name != null && !name.trim().isEmpty()) p.name = name.trim();
            p.versionId = orEmpty(MinimalJson.asString(root.get("versionId")));
            p.summary = orEmpty(MinimalJson.asString(root.get("summary")));

            Map<String, Object> deps = MinimalJson.asMap(root.get("dependencies"));
            p.minecraft = MinimalJson.asString(deps.get("minecraft"));
            if (p.minecraft == null) throw new IOException("Il modpack non indica la versione di Minecraft");
            for (String key : new String[]{"fabric-loader", "quilt-loader", "neoforge", "forge"}) {
                String v = MinimalJson.asString(deps.get(key));
                if (v != null) { p.loaderKey = key; p.loaderVersion = v; break; }
            }

            for (Object o : MinimalJson.asList(root.get("files"))) {
                Map<String, Object> m = MinimalJson.asMap(o);
                PackFile f = new PackFile();
                f.path = MinimalJson.asString(m.get("path"));
                Map<String, Object> hashes = MinimalJson.asMap(m.get("hashes"));
                f.sha1 = MinimalJson.asString(hashes.get("sha1"));
                f.sha512 = MinimalJson.asString(hashes.get("sha512"));
                for (Object d : MinimalJson.asList(m.get("downloads"))) {
                    if (d instanceof String) f.downloads.add((String) d);
                }
                f.clientUnsupported = "unsupported".equals(
                        MinimalJson.asString(MinimalJson.asMap(m.get("env")).get("client")));
                if (f.path != null) p.files.add(f);
            }
            return p;
        }
    }

    // ================= IMPORTAZIONE =================

    public Result importPack(File mrpack, HttpUtil.Progress progress) throws IOException {
        Pack pack = read(mrpack);
        logger.log("Modpack: " + pack.name + " " + pack.versionId + " (Minecraft " + pack.minecraft
                + (pack.loaderKey != null ? ", " + pack.loaderKey + " " + pack.loaderVersion : ", vanilla") + ")");

        ensureVanilla(pack.minecraft);
        String versionId = installLoader(pack);

        String instanceName = SafeFiles.safeName(pack.name);
        File instance = new File(new File(gameDir, "instances"), instanceName);
        instance.mkdirs();

        int total = pack.files.size();
        int done = 0;
        for (PackFile f : pack.files) {
            if (!f.clientUnsupported) downloadFile(f, instance);
            done++;
            if (progress != null) progress.update(done, total);
        }

        copyOverrides(mrpack, instance);
        InstanceLinks.prepare(new File(gameDir), instance, logger);

        Result r = new Result();
        r.profileName = pack.name;
        r.versionJar = versionId + ".jar";
        r.instanceName = instanceName;
        return r;
    }

    private void ensureVanilla(String mc) throws IOException {
        if (VersionDownloader.isInstalled(gameDir, mc)) return;
        logger.log("Scarico Minecraft " + mc + " ...");
        VersionCatalog.Entry found = null;
        for (List<VersionCatalog.Entry> list : new VersionCatalog(gameDir).load(logger).values()) {
            for (VersionCatalog.Entry e : list) if (e.id.equals(mc)) found = e;
        }
        if (found == null) throw new IOException("Minecraft " + mc + " non e' nel catalogo Mojang");
        new VersionDownloader(gameDir, logger).download(found, null);
    }

    /** Installa il loader richiesto (se serve) e ritorna l'id della versione da avviare. */
    private String installLoader(Pack p) throws IOException {
        if (p.loaderKey == null) return p.minecraft;

        ModLoaderKind kind;
        String id;
        String loaderArg = p.loaderVersion;
        switch (p.loaderKey) {
            case "fabric-loader": kind = ModLoaderKind.FABRIC;   id = p.minecraft + "-fabric-" + p.loaderVersion; break;
            case "quilt-loader":  kind = ModLoaderKind.QUILT;    id = p.minecraft + "-quilt-" + p.loaderVersion;  break;
            case "neoforge":      kind = ModLoaderKind.NEOFORGE; id = "neoforge-" + p.loaderVersion;              break;
            default:              kind = ModLoaderKind.FORGE;    id = p.minecraft + "-forge-" + p.loaderVersion;
                                  loaderArg = p.minecraft + "-" + p.loaderVersion;                                break;
        }
        if (new File(new File(gameDir, "versions"), id + ".jar").isFile()) {
            logger.log("Loader gia' installato: " + id);
            return id;
        }
        logger.log("Installo il loader " + p.loaderKey + " " + p.loaderVersion + " ...");
        return loaderInstaller.install(kind, p.minecraft, loaderArg, javaProvider);
    }

    private void downloadFile(PackFile f, File instance) throws IOException {
        File target = new File(instance, f.path.replace('/', File.separatorChar));
        if (!SafeFiles.isInside(instance, target)) {
            throw new IOException("Percorso non valido nel modpack (fuori dall'istanza): " + f.path);
        }
        if (target.isFile() && f.sha1 != null && f.sha1.equalsIgnoreCase(SafeFiles.sha1(target))) return;

        IOException last = null;
        for (String url : f.downloads) {
            if (!isAllowedUrl(url)) {
                last = new IOException("Host non consentito dalla specifica .mrpack: " + url);
                continue;
            }
            try {
                logger.log("Scarico " + f.path);
                HttpUtil.download(url, target, f.sha1, null);
                if (f.sha512 != null && !f.sha512.equalsIgnoreCase(SafeFiles.sha512(target))) {
                    target.delete();
                    throw new IOException("SHA-512 non corrispondente per " + f.path);
                }
                return;
            } catch (IOException e) {
                last = e;
            }
        }
        throw last != null ? last : new IOException("Nessun link di download per " + f.path);
    }

    static boolean isAllowedUrl(String url) {
        try {
            URI u = new URI(url);
            return "https".equalsIgnoreCase(u.getScheme()) && u.getHost() != null
                    && ALLOWED_HOSTS.contains(u.getHost().toLowerCase());
        } catch (Exception e) {
            return false;
        }
    }

    /** overrides/ poi client-overrides/ (che vince): contenuto copiato nell'istanza. */
    private void copyOverrides(File mrpack, File instance) throws IOException {
        try (ZipFile zip = new ZipFile(mrpack)) {
            for (String prefix : new String[]{"overrides/", "client-overrides/"}) {
                Enumeration<? extends ZipEntry> en = zip.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    if (e.isDirectory() || !e.getName().startsWith(prefix)) continue;
                    String rel = e.getName().substring(prefix.length());
                    File target = new File(instance, rel.replace('/', File.separatorChar));
                    if (!SafeFiles.isInside(instance, target)) {
                        throw new IOException("Percorso non valido negli overrides: " + e.getName());
                    }
                    target.getParentFile().mkdirs();
                    try (InputStream in = zip.getInputStream(e)) {
                        Files.copy(in, target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private static String orEmpty(String s) { return s == null ? "" : s; }
}
