import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Installa un progetto Modrinth (mod, resource pack, shader) scaricando l'ultima versione compatibile
 * con loader e versione di gioco, e per le mod anche le dipendenze obbligatorie.
 */
public final class ModrinthInstaller {

    private final ModrinthClient client;
    private final File targetDir;
    private final List<String> loaders;
    private final List<String> gameVersions;
    private final boolean isMod;
    private final LibraryManager.Logger logger;

    /** loaders: per le mod (es. ["fabric"]); null/vuoto per resource pack e shader. */
    public ModrinthInstaller(ModrinthClient client, File targetDir, List<String> loaders, String gameVersion,
                             boolean isMod, LibraryManager.Logger logger) {
        this.client = client;
        this.targetDir = targetDir;
        this.loaders = loaders;
        this.gameVersions = gameVersion == null ? null : Arrays.asList(gameVersion);
        this.isMod = isMod;
        this.logger = logger;
    }

    /** Ritorna i nomi dei file installati (progetto + dipendenze). */
    public List<String> install(String projectId, HttpUtil.Progress progress) throws IOException {
        List<String> installed = new ArrayList<>();
        installProject(projectId, new HashSet<String>(), installed, progress, 0);
        return installed;
    }

    private void installProject(String projectId, Set<String> visited, List<String> installed,
                                HttpUtil.Progress progress, int depth) throws IOException {
        if (!visited.add(projectId) || depth > 6) return;

        List<ModrinthClient.VersionInfo> versions = client.versions(projectId, isMod ? loaders : null, gameVersions);
        ModrinthClient.VersionInfo best = ModrinthClient.pickBest(versions);
        if (best == null) {
            throw new IOException("Nessuna versione compatibile (" + describeTarget() + ") per il progetto " + projectId);
        }
        installVersion(best, visited, installed, progress, depth);
    }

    private void installVersion(ModrinthClient.VersionInfo version, Set<String> visited, List<String> installed,
                                HttpUtil.Progress progress, int depth) throws IOException {
        ModrinthClient.FileInfo file = version.primaryFile();
        if (file == null) throw new IOException("La versione " + version.versionNumber + " non ha file scaricabili");

        String name = cleanFileName(file.filename);
        File target = new File(targetDir, name);
        if (target.isFile() && file.sha1 != null && file.sha1.equalsIgnoreCase(SafeFiles.sha1(target))) {
            logger.log("Gia' presente: " + name);
        } else {
            logger.log("Scarico " + name + " ...");
            targetDir.mkdirs();
            HttpUtil.download(file.url, target, file.sha1, progress);
            installed.add(name);
        }

        if (!isMod) return;
        for (ModrinthClient.Dep dep : version.deps) {
            if (!"required".equals(dep.type) || dep.projectId == null) continue;
            if (dep.versionId != null && !visited.contains(dep.projectId)) {
                // il progetto chiede una versione precisa
                visited.add(dep.projectId);
                installVersion(client.version(dep.versionId), visited, installed, progress, depth + 1);
            } else {
                installProject(dep.projectId, visited, installed, progress, depth + 1);
            }
        }
    }

    private String describeTarget() {
        return (loaders == null ? "" : loaders + " ") + (gameVersions == null ? "" : gameVersions);
    }

    /** Solo il nome del file: niente percorsi (difesa da nomi come "../x.jar"). */
    static String cleanFileName(String name) {
        String n = name.replace('\\', '/');
        n = n.substring(n.lastIndexOf('/') + 1);
        return SafeFiles.safeName(n.isEmpty() ? "file.jar" : n).replaceAll("^\\.+", "_");
    }
}
