import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Controlla se le mod installate hanno una versione piu' nuova su Modrinth. Il riconoscimento
 * e' per hash del file (SHA-1), quindi funziona anche per mod scaricate a mano; quelle che
 * Modrinth non conosce vengono semplicemente ignorate.
 */
public final class ModUpdater {

    public static final class Update {
        public File file;
        public ModrinthClient.VersionInfo current;
        public ModrinthClient.VersionInfo latest;

        @Override public String toString() {
            return file.getName() + "  ->  " + latest.primaryFile().filename + "  (" + latest.versionNumber + ")";
        }
    }

    private final ModrinthClient client;

    public ModUpdater(ModrinthClient client) {
        this.client = client;
    }

    public List<Update> check(File modsDir, List<String> loaders, String gameVersion) throws IOException {
        List<Update> updates = new ArrayList<>();
        File[] jars = modsDir.listFiles((d, n) -> n.toLowerCase().endsWith(".jar"));
        if (jars == null || jars.length == 0) return updates;

        List<String> hashes = new ArrayList<>();
        java.util.Map<String, File> byHash = new java.util.HashMap<>();
        for (File jar : jars) {
            String h = SafeFiles.sha1(jar);
            hashes.add(h);
            byHash.put(h, jar);
        }

        Map<String, ModrinthClient.VersionInfo> current = client.versionsByHashes(hashes);
        if (current.isEmpty()) return updates;
        Map<String, ModrinthClient.VersionInfo> latest =
                client.latestForHashes(new ArrayList<>(current.keySet()), loaders, Arrays.asList(gameVersion));

        for (Map.Entry<String, ModrinthClient.VersionInfo> e : latest.entrySet()) {
            ModrinthClient.VersionInfo cur = current.get(e.getKey());
            ModrinthClient.VersionInfo newer = e.getValue();
            File file = byHash.get(e.getKey());
            if (cur == null || file == null || newer.primaryFile() == null) continue;
            if (!newer.id.equals(cur.id)) {
                Update u = new Update();
                u.file = file;
                u.current = cur;
                u.latest = newer;
                updates.add(u);
            }
        }
        return updates;
    }

    /** Scarica la versione nuova accanto alla vecchia e sposta la vecchia in mods-backup/. */
    public void apply(Update u, File backupDir, HttpUtil.Progress progress) throws IOException {
        ModrinthClient.FileInfo nf = u.latest.primaryFile();
        File dir = u.file.getParentFile();
        File target = new File(dir, ModrinthInstaller.cleanFileName(nf.filename));
        HttpUtil.download(nf.url, target, nf.sha1, progress);
        if (!target.equals(u.file)) {
            backupDir.mkdirs();
            Files.move(u.file.toPath(), new File(backupDir, u.file.getName()).toPath(),
                    StandardCopyOption.REPLACE_EXISTING);
        }
    }
}
