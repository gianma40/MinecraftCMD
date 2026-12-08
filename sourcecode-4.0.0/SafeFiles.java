import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;

/**
 * Operazioni sui file che NON seguono mai i collegamenti.
 *
 * Importante perche' le istanze dei loader hanno saves/, resourcepacks/, ecc. collegate (junction o
 * link simbolici) alla cartella principale: una cancellazione "normale" che entra in quei collegamenti
 * cancellerebbe i mondi veri. Qui un collegamento viene sempre rimosso come collegamento, senza
 * toccare quello a cui punta.
 */
public final class SafeFiles {
    private SafeFiles() { }

    /** Link simbolico oppure junction di Windows. */
    public static boolean isLink(Path p) {
        try {
            BasicFileAttributes a = Files.readAttributes(p, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            return a.isSymbolicLink() || a.isOther();
        } catch (IOException e) {
            return false;
        }
    }

    public static void deleteRecursive(Path p) throws IOException {
        if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS)) return;
        if (isLink(p)) {
            Files.delete(p);              // solo il collegamento
            return;
        }
        if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) {
            try (DirectoryStream<Path> children = Files.newDirectoryStream(p)) {
                for (Path c : children) deleteRecursive(c);
            }
        }
        Files.delete(p);
    }

    /** Dimensione totale, senza entrare nei collegamenti. */
    public static long size(Path p) {
        try {
            if (!Files.exists(p, LinkOption.NOFOLLOW_LINKS) || isLink(p)) return 0;
            if (Files.isDirectory(p, LinkOption.NOFOLLOW_LINKS)) {
                long total = 0;
                try (DirectoryStream<Path> children = Files.newDirectoryStream(p)) {
                    for (Path c : children) total += size(c);
                }
                return total;
            }
            return Files.size(p);
        } catch (IOException e) {
            return 0;
        }
    }

    public static String human(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double v = bytes;
        String[] u = {"KB", "MB", "GB", "TB"};
        int i = -1;
        while (v >= 1024 && i < u.length - 1) { v /= 1024; i++; }
        return String.format(java.util.Locale.ROOT, "%.1f %s", v, u[i]);
    }

    public static String sha1(File f) throws IOException {
        return digest(f, "SHA-1");
    }

    public static String sha512(File f) throws IOException {
        return digest(f, "SHA-512");
    }

    private static String digest(File f, String algo) throws IOException {
        try (InputStream in = Files.newInputStream(f.toPath())) {
            MessageDigest md = MessageDigest.getInstance(algo);
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) != -1) md.update(buf, 0, n);
            return HttpUtil.hex(md.digest());
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    /** Nome sicuro come nome di cartella (niente separatori o caratteri riservati di Windows). */
    public static String safeName(String s) {
        String n = s == null ? "" : s.trim().replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", "_").replaceAll("\\.+$", "");
        if (n.isEmpty() || n.equals(".") || n.equals("..")) n = "profilo";
        return n.length() > 60 ? n.substring(0, 60).trim() : n;
    }

    /** True se child sta dentro parent (percorsi normalizzati): protezione "zip slip" e simili. */
    public static boolean isInside(File parent, File child) {
        Path p = parent.toPath().toAbsolutePath().normalize();
        Path c = child.toPath().toAbsolutePath().normalize();
        return c.startsWith(p) && !c.equals(p);
    }
}
