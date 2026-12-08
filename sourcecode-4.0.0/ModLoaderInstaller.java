import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Installa i mod loader: Fabric (delegando a {@link FabricInstaller}), Quilt,
 * Forge e NeoForge.
 *
 *  - Fabric e Quilt: il meta server restituisce un version json completo
 *    (con inheritsFrom), lo salviamo in versions/&lt;id&gt;/ + jar segnaposto.
 *  - Forge e NeoForge: non esiste un json pronto. Il loader va "costruito"
 *    dall'installer ufficiale (patcha il client con dei processor), quindi
 *    scarichiamo l'installer dal Maven ufficiale e lo eseguiamo in modalita'
 *    headless (--installClient) puntando alla cartella di gioco. L'installer
 *    scarica da solo librerie e json in libraries/ e versions/&lt;id&gt;/.
 *
 * Le liste di versioni arrivano dai metadati Maven ufficiali.
 */
public final class ModLoaderInstaller {

    /** Fornisce l'eseguibile java con cui lanciare gli installer Forge/NeoForge. */
    public interface JavaProvider {
        File javaFor(String gameVersion) throws IOException;
    }

    public static final class LoaderEntry {
        /** Valore usato per scaricare/installare (es. "1.20.1-47.2.0" per Forge). */
        public final String version;
        /** Testo mostrato nel menu. */
        public final String label;

        LoaderEntry(String version, String label) {
            this.version = version;
            this.label = label;
        }

        @Override public String toString() { return label; }
    }

    private static final String FORGE_MAVEN = "https://maven.minecraftforge.net/net/minecraftforge/forge/";
    private static final String FORGE_PROMOS =
            "https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json";
    private static final String NEOFORGE_MAVEN = "https://maven.neoforged.net/releases/net/neoforged/neoforge/";
    private static final String QUILT_META = "https://meta.quiltmc.org/v3/versions";

    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 60000;

    private final String gameDir;
    private final LibraryManager.Logger logger;
    private final FabricInstaller fabric;

    public ModLoaderInstaller(String gameDir, LibraryManager.Logger logger) {
        this.gameDir = gameDir;
        this.logger = logger;
        this.fabric = new FabricInstaller(gameDir, logger);
    }

    // ================= ELENCO VERSIONI LOADER =================

    public List<LoaderEntry> listLoaders(ModLoaderKind kind, String gameVersion) throws IOException {
        switch (kind) {
            case FABRIC: {
                List<LoaderEntry> out = new ArrayList<>();
                for (FabricInstaller.LoaderEntry e : fabric.listLoaders(gameVersion)) {
                    out.add(new LoaderEntry(e.version, e.toString()));
                }
                return out;
            }
            case QUILT:    return listQuilt(gameVersion);
            case FORGE:    return listForge(gameVersion);
            case NEOFORGE: return listNeoForge(gameVersion);
            default:
                throw new IOException("Mod loader non supportato: " + kind);
        }
    }

    private List<LoaderEntry> listForge(String gameVersion) throws IOException {
        List<String> all = mavenVersions(FORGE_MAVEN + "maven-metadata.xml");
        String prefix = gameVersion + "-";

        String recommended = null;
        String latest = null;
        try { // best-effort: se le "promotions" non rispondono, la lista si mostra lo stesso
            Map<String, Object> promos = MinimalJson.asMap(
                    MinimalJson.parseObject(httpGetString(FORGE_PROMOS)).get("promos"));
            recommended = MinimalJson.asString(promos.get(gameVersion + "-recommended"));
            latest = MinimalJson.asString(promos.get(gameVersion + "-latest"));
        } catch (Exception ignored) {
        }

        List<LoaderEntry> out = new ArrayList<>();
        for (String v : all) {
            if (!v.startsWith(prefix)) continue;
            String shortVer = v.substring(prefix.length());
            String label = shortVer;
            if (shortVer.equals(recommended)) label += "  (recommended)";
            else if (shortVer.equals(latest)) label += "  (latest)";
            out.add(new LoaderEntry(v, label));
        }
        Collections.reverse(out); // Maven li elenca dal piu' vecchio al piu' nuovo
        return out;
    }

    private List<LoaderEntry> listNeoForge(String gameVersion) throws IOException {
        String prefix = neoForgePrefix(gameVersion);
        if (prefix == null) return new ArrayList<>();
        List<LoaderEntry> out = new ArrayList<>();
        for (String v : mavenVersions(NEOFORGE_MAVEN + "maven-metadata.xml")) {
            if (!v.startsWith(prefix)) continue;
            out.add(new LoaderEntry(v, v + (isPreRelease(v) ? "  (beta)" : "")));
        }
        Collections.reverse(out);
        return out;
    }

    /**
     * NeoForge numera le versioni in base a Minecraft: 1.21.1 -> "21.1.x",
     * 1.21 -> "21.0.x", 1.20.4 -> "20.4.x". Per le numerazioni nuove di
     * Minecraft (senza il "1." iniziale) usiamo la versione cosi' com'e' come prefisso.
     */
    static String neoForgePrefix(String mc) {
        String[] p = mc.split("\\.");
        if (p.length >= 2 && p[0].equals("1")) {
            String a = p[1];
            String b = p.length >= 3 ? p[2] : "0";
            if (!a.matches("\\d+") || !b.matches("\\d+")) return null; // snapshot/pre-release
            return a + "." + b + ".";
        }
        if (p.length >= 2 && mc.matches("\\d+(\\.\\d+)+")) return mc + ".";
        return null;
    }

    private List<LoaderEntry> listQuilt(String gameVersion) throws IOException {
        String json = httpGetString(QUILT_META + "/loader/" + gameVersion);
        List<Object> arr = MinimalJson.asList(MinimalJson.parseObject("{\"x\":" + json + "}").get("x"));
        List<LoaderEntry> out = new ArrayList<>();
        for (Object o : arr) {
            Map<String, Object> loader = MinimalJson.asMap(MinimalJson.asMap(o).get("loader"));
            String ver = MinimalJson.asString(loader.get("version"));
            if (ver != null) out.add(new LoaderEntry(ver, ver + (isPreRelease(ver) ? "  (beta)" : "")));
        }
        return out;
    }

    private static boolean isPreRelease(String v) {
        String s = v.toLowerCase();
        return s.contains("beta") || s.contains("alpha") || s.contains("pre") || s.contains("rc");
    }

    private List<String> mavenVersions(String metadataUrl) throws IOException {
        String xml = httpGetString(metadataUrl);
        Matcher m = Pattern.compile("<version>([^<]+)</version>").matcher(xml);
        List<String> out = new ArrayList<>();
        while (m.find()) out.add(m.group(1).trim());
        if (out.isEmpty()) throw new IOException("Metadati Maven vuoti o in formato inatteso: " + metadataUrl);
        return out;
    }

    // ================= INSTALLAZIONE =================

    /** Installa il loader e ritorna l'id della versione creata (cartella in versions/). */
    public String install(ModLoaderKind kind, String gameVersion, String loaderVersion,
                          JavaProvider javaProvider) throws IOException {
        switch (kind) {
            case FABRIC:
                return fabric.install(gameVersion, loaderVersion);
            case QUILT:
                return installQuilt(gameVersion, loaderVersion);
            case FORGE:
                return installWithInstaller(kind, gameVersion,
                        "forge-" + loaderVersion + "-installer.jar",
                        FORGE_MAVEN + loaderVersion + "/forge-" + loaderVersion + "-installer.jar",
                        new String[]{"--installClient"}, javaProvider);
            case NEOFORGE:
                return installWithInstaller(kind, gameVersion,
                        "neoforge-" + loaderVersion + "-installer.jar",
                        NEOFORGE_MAVEN + loaderVersion + "/neoforge-" + loaderVersion + "-installer.jar",
                        new String[]{"--installClient", "--install-client"}, javaProvider);
            default:
                throw new IOException("Mod loader non supportato: " + kind);
        }
    }

    private String installQuilt(String gameVersion, String loaderVersion) throws IOException {
        String url = QUILT_META + "/loader/" + gameVersion + "/" + loaderVersion + "/profile/json";
        logger.log("Scarico profilo Quilt " + loaderVersion + " per " + gameVersion + " ...");
        String profileJson = httpGetString(url);

        Map<String, Object> parsed = MinimalJson.parseObject(profileJson);
        if (MinimalJson.asString(parsed.get("inheritsFrom")) == null) {
            throw new IOException("Il profilo Quilt non dichiara inheritsFrom (json inatteso)");
        }

        String id = gameVersion + "-quilt-" + loaderVersion;
        File targetDir = new File(new File(gameDir, "versions"), id);
        targetDir.mkdirs();
        Files.write(new File(targetDir, id + ".json").toPath(), profileJson.getBytes(StandardCharsets.UTF_8));
        ensurePlaceholderJar(id);
        logger.log("Quilt installato: " + id);
        return id;
    }

    private String installWithInstaller(ModLoaderKind kind, String gameVersion, String installerName,
                                        String installerUrl, String[] installFlags,
                                        JavaProvider javaProvider) throws IOException {
        String label = kind == ModLoaderKind.NEOFORGE ? "NeoForge" : "Forge";

        ensureVanillaLayout(gameVersion);
        ensureLauncherProfiles();

        File installersDir = new File(gameDir, "installers");
        installersDir.mkdirs();
        File installer = new File(installersDir, installerName);
        if (!installer.isFile() || installer.length() == 0) {
            logger.log("Scarico installer " + label + ": " + installerUrl);
            File tmp = new File(installer.getAbsolutePath() + ".part");
            httpDownloadToFile(installerUrl, tmp);
            Files.move(tmp.toPath(), installer.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }

        String expectedId = readProfileVersionId(installer);
        Set<String> before = listVersionDirs();

        File java = javaProvider.javaFor(gameVersion);
        // "java" nudo (dal campo manuale) e' un comando nel PATH: getAbsolutePath() lo trasformerebbe in cwd/java.
        String javaCmd = java.isAbsolute() ? java.getAbsolutePath() : java.getPath();
        logger.log("Eseguo l'installer " + label + " con " + javaCmd
                + " (puo' richiedere qualche minuto)...");

        IOException last = null;
        boolean ok = false;
        for (String flag : installFlags) {
            List<String> cmd = new ArrayList<>();
            cmd.add(javaCmd);
            cmd.add("-jar");
            cmd.add(installer.getAbsolutePath());
            cmd.add(flag);
            cmd.add(new File(gameDir).getAbsolutePath());

            StringBuilder output = new StringBuilder();
            int exit = runAndLog(cmd, output);
            if (exit == 0) {
                ok = true;
                break;
            }
            last = new IOException("L'installer " + label + " e' terminato con codice " + exit
                    + " (vedi il log del launcher per i dettagli)");
            // Se l'opzione non e' riconosciuta proviamo il nome alternativo, altrimenti e' un errore vero.
            if (!output.toString().toLowerCase().contains("recogni")) break;
        }
        if (!ok) throw last != null ? last : new IOException("Installer " + label + " non eseguito");

        String id = resolveInstalledId(expectedId, before, gameVersion);
        ensurePlaceholderJar(id);
        logger.log(label + " installato: " + id);
        return id;
    }

    /** Esegue il comando inoltrando ogni riga di output al log del launcher. */
    private int runAndLog(List<String> cmd, StringBuilder captured) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(new File(gameDir));
        pb.redirectErrorStream(true);
        Process p = pb.start();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                captured.append(line).append('\n');
                logger.log("[installer] " + line);
            }
        }
        try {
            return p.waitFor();
        } catch (InterruptedException e) {
            p.destroyForcibly();
            Thread.currentThread().interrupt();
            throw new IOException("Installazione interrotta");
        }
    }

    // ---- prerequisiti dell'installer ----

    /**
     * L'installer si aspetta il layout versions/&lt;mc&gt;/&lt;mc&gt;.json + .jar, mentre il launcher
     * tiene i file vanilla "piatti" (versions/&lt;mc&gt;.json + .jar). Li rendiamo disponibili
     * anche nel layout atteso (hard link, altrimenti copia) senza toccare gli originali.
     */
    private void ensureVanillaLayout(String mc) throws IOException {
        File versions = new File(gameDir, "versions");
        File sub = new File(versions, mc);
        sub.mkdirs();

        // json: copia semplice
        File flatJson = new File(versions, mc + ".json");
        File nestedJson = new File(sub, mc + ".json");
        if (!nestedJson.isFile()) {
            if (!flatJson.isFile()) {
                throw new IOException("Manca versions/" + mc + ".json: scarica prima la versione vanilla con \"Scarica versioni...\".");
            }
            Files.copy(flatJson.toPath(), nestedJson.toPath(), StandardCopyOption.REPLACE_EXISTING);
        }

        // jar: l'installer ricalcola dei file (client-extra, ecc.) e ne controlla l'hash, quindi deve
        // partire dal jar ORIGINALE Mojang. Se quello in versions/ e' stato modificato (es. META-INF
        // rimosso con StripMetaInf) l'installer fallisce con "Processor failed, invalid outputs".
        // Per l'installer usiamo quindi una copia verificata, senza toccare il jar del launcher.
        Map<String, Object> client = MinimalJson.asMap(MinimalJson.asMap(
                MinimalJson.parseObject(new String(Files.readAllBytes(nestedJson.toPath()), StandardCharsets.UTF_8))
                        .get("downloads")).get("client"));
        String sha1 = MinimalJson.asString(client.get("sha1"));
        String url = MinimalJson.asString(client.get("url"));

        File flatJar = new File(versions, mc + ".jar");
        File nestedJar = new File(sub, mc + ".jar");

        if (sha1 == null) { // json senza hash (versioni molto vecchie): nessuna verifica possibile
            if (!nestedJar.isFile()) {
                if (!flatJar.isFile()) throw new IOException("Manca versions/" + mc + ".jar: scarica prima la versione vanilla con \"Scarica versioni...\".");
                Files.copy(flatJar.toPath(), nestedJar.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            return;
        }

        if (nestedJar.isFile() && sha1.equalsIgnoreCase(sha1Of(nestedJar))) return;
        Files.deleteIfExists(nestedJar.toPath()); // se era un hard link, cade solo il link

        if (flatJar.isFile() && sha1.equalsIgnoreCase(sha1Of(flatJar))) {
            Files.copy(flatJar.toPath(), nestedJar.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return;
        }
        if (url == null) throw new IOException("Il jar vanilla " + mc + " non e' quello originale e il json non indica dove scaricarlo.");
        logger.log("Il jar " + mc + ".jar in versions/ differisce dall'originale Mojang (modificato?): "
                + "scarico una copia pulita solo per l'installer (il tuo file non viene toccato).");
        File tmp = new File(nestedJar.getAbsolutePath() + ".part");
        httpDownloadToFile(url, tmp);
        if (!sha1.equalsIgnoreCase(sha1Of(tmp))) {
            tmp.delete();
            throw new IOException("SHA-1 del jar vanilla scaricato non corrispondente");
        }
        Files.move(tmp.toPath(), nestedJar.toPath(), StandardCopyOption.REPLACE_EXISTING);
    }

    private static String sha1Of(File f) throws IOException {
        try (InputStream in = Files.newInputStream(f.toPath())) {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) md.update(buf, 0, n);
            StringBuilder sb = new StringBuilder();
            for (byte x : md.digest()) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    /** L'installer rifiuta le cartelle senza launcher_profiles.json. Se manca ne creiamo uno vuoto. */
    private void ensureLauncherProfiles() throws IOException {
        File f = new File(gameDir, "launcher_profiles.json");
        if (!f.isFile()) {
            Files.write(f.toPath(), "{\"profiles\":{},\"version\":3}".getBytes(StandardCharsets.UTF_8));
        }
    }

    private Set<String> listVersionDirs() {
        Set<String> out = new HashSet<>();
        File[] dirs = new File(gameDir, "versions").listFiles(File::isDirectory);
        if (dirs != null) for (File d : dirs) out.add(d.getName());
        return out;
    }

    /** Id della versione che l'installer produce, letto da install_profile.json (null se non determinabile). */
    private String readProfileVersionId(File installerJar) {
        try (ZipFile zip = new ZipFile(installerJar)) {
            ZipEntry e = zip.getEntry("install_profile.json");
            if (e == null) return null;
            String text;
            try (InputStream in = zip.getInputStream(e); ByteArrayOutputStream buf = new ByteArrayOutputStream()) {
                byte[] data = new byte[8192];
                int n;
                while ((n = in.read(data)) != -1) buf.write(data, 0, n);
                text = buf.toString("UTF-8");
            }
            Map<String, Object> profile = MinimalJson.parseObject(text);
            String id = MinimalJson.asString(profile.get("version"));            // formato moderno (1.13+)
            if (id == null) {
                id = MinimalJson.asString(MinimalJson.asMap(profile.get("versionInfo")).get("id")); // legacy
            }
            return id;
        } catch (Exception ex) {
            logger.log("Impossibile leggere install_profile.json dall'installer: " + ex.getMessage());
            return null;
        }
    }

    private String resolveInstalledId(String expectedId, Set<String> before, String gameVersion) throws IOException {
        if (expectedId != null && hasVersionJson(expectedId)) return expectedId;

        List<String> created = new ArrayList<>();
        for (String d : listVersionDirs()) {
            if (!before.contains(d) && !d.equals(gameVersion) && hasVersionJson(d)) created.add(d);
        }
        if (created.size() == 1) return created.get(0);
        throw new IOException("L'installer e' terminato ma non trovo il profilo creato in versions/"
                + (expectedId != null ? " (atteso: " + expectedId + ")" : ""));
    }

    private boolean hasVersionJson(String id) {
        return new File(new File(gameDir, "versions"), id + File.separator + id + ".json").isFile()
                || new File(new File(gameDir, "versions"), id + ".json").isFile();
    }

    /** Il launcher elenca le versioni dai file .jar: come per Fabric ne creiamo uno segnaposto. */
    private void ensurePlaceholderJar(String id) throws IOException {
        File jar = new File(new File(gameDir, "versions"), id + ".jar");
        if (jar.isFile()) return;
        try (java.util.zip.ZipOutputStream zos =
                     new java.util.zip.ZipOutputStream(Files.newOutputStream(jar.toPath()))) {
            zos.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            zos.write("Manifest-Version: 1.0\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
    }

    // ================= HTTP =================

    private HttpURLConnection open(String url) throws IOException {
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

    private String httpGetString(String url) throws IOException {
        HttpURLConnection conn = open(url);
        try (InputStream in = conn.getInputStream(); ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
            byte[] data = new byte[8192];
            int read;
            while ((read = in.read(data)) != -1) buffer.write(data, 0, read);
            return buffer.toString("UTF-8");
        } finally {
            conn.disconnect();
        }
    }

    private void httpDownloadToFile(String url, File target) throws IOException {
        HttpURLConnection conn = open(url);
        try (InputStream in = conn.getInputStream();
             java.io.FileOutputStream out = new java.io.FileOutputStream(target)) {
            byte[] data = new byte[16384];
            int read;
            while ((read = in.read(data)) != -1) out.write(data, 0, read);
        } finally {
            conn.disconnect();
        }
    }
}
