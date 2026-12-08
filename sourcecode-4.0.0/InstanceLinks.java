import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;

/**
 * Le istanze dei loader (instances/&lt;versione&gt;) hanno mods/ e config/ propri, ma condividono
 * con la cartella principale tutto il resto: mondi, resource pack, shader, screenshot.
 *
 * Come: nell'istanza, saves/, resourcepacks/, shaderpacks/ e screenshots/ diventano un
 * COLLEGAMENTO alla cartella omonima della radice (junction su Windows, link simbolico altrove;
 * le junction non richiedono privilegi di amministratore). Il gioco non se ne accorge.
 *
 * options.txt e servers.dat NON si collegano (il gioco li riscrive in modo che romperebbe un link):
 * vengono copiati una volta sola alla creazione dell'istanza, cosi' impostazioni e server
 * di partenza sono quelli che hai gia'.
 *
 * Mai distruttivo: se nell'istanza esiste gia' una cartella con dei contenuti, questi vengono
 * SPOSTATI nella cartella principale (in caso di nomi uguali l'elemento dell'istanza si tiene con
 * il suffisso "-istanza"), poi si crea il collegamento.
 */
public final class InstanceLinks {

    private static final String[] SHARED_DIRS = {"saves", "resourcepacks", "shaderpacks", "screenshots"};
    private static final String[] COPY_ONCE_FILES = {"options.txt", "optionsof.txt", "optionsshaders.txt", "servers.dat"};

    private InstanceLinks() { }

    public static void prepare(File mainDir, File instanceDir, LibraryManager.Logger logger) {
        instanceDir.mkdirs();

        for (String name : COPY_ONCE_FILES) {
            File src = new File(mainDir, name);
            File dst = new File(instanceDir, name);
            if (src.isFile() && !dst.exists()) {
                try {
                    Files.copy(src.toPath(), dst.toPath());
                } catch (IOException e) {
                    logger.log("Istanza: impossibile copiare " + name + ": " + e.getMessage());
                }
            }
        }

        for (String name : SHARED_DIRS) {
            File target = new File(mainDir, name);
            File link = new File(instanceDir, name);
            try {
                target.mkdirs();
                linkDir(link, target, logger);
            } catch (Exception e) {
                logger.log("Istanza: cartella \"" + name + "\" non condivisa (" + e.getMessage()
                        + "): il gioco usera' una cartella separata.");
            }
        }
    }

    private static void linkDir(File link, File target, LibraryManager.Logger logger) throws IOException {
        Path lp = link.toPath();

        if (Files.exists(lp, LinkOption.NOFOLLOW_LINKS)) {
            BasicFileAttributes a = Files.readAttributes(lp, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (a.isSymbolicLink() || a.isOther()) return; // gia' un collegamento (symlink o junction)

            // cartella vera: se ha contenuti li portiamo nella cartella principale prima di sostituirla
            File[] children = link.listFiles();
            if (children != null) {
                for (File child : children) {
                    File dest = new File(target, child.getName());
                    if (dest.exists()) dest = new File(target, child.getName() + "-istanza");
                    Files.move(child.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE);
                }
                if (children.length > 0) {
                    logger.log("Istanza: spostati " + children.length + " elementi di \"" + link.getName()
                            + "\" nella cartella principale (ora condivisa).");
                }
            }
            Files.delete(lp);
        }

        link.getParentFile().mkdirs();
        if (System.getProperty("os.name").toLowerCase().contains("win")) {
            createJunction(link, target);
        } else {
            Files.createSymbolicLink(lp, target.toPath().toAbsolutePath());
        }
        logger.log("Istanza: \"" + link.getName() + "\" condivisa con la cartella principale.");
    }

    private static void createJunction(File link, File target) throws IOException {
        Process p = new ProcessBuilder("cmd", "/c", "mklink", "/J",
                link.getAbsolutePath(), target.getAbsolutePath())
                .redirectErrorStream(true).start();
        StringBuilder out = new StringBuilder();
        try (java.io.BufferedReader r = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()))) {
            String line;
            while ((line = r.readLine()) != null) out.append(line).append(' ');
        }
        try {
            if (p.waitFor() != 0) throw new IOException("mklink: " + out.toString().trim());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrotto");
        }
    }
}
