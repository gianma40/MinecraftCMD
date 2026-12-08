import java.io.*;
import java.util.zip.*;

// ================= StripMetaInf =================
// Rimuove la cartella META-INF/ da un jar SENZA mai estrarre i singoli
// file su disco: legge il jar di partenza e scrive quello di uscita in
// streaming, entry per entry, copiando solo i byte.
//
// Perche' non usare "jar xf" + "jar cf" (approccio del vecchio
// RimuoviMetaInf.bat)? Perche' alcuni jar di Minecraft contengono classi
// con nomi riservati da Windows fin dai tempi di MS-DOS (CON, PRN, AUX,
// NUL, COM1-9, LPT1-9) - ad esempio "aux.class". Windows non permette di
// CREARE un file reale con questi nomi, quindi estrarli su disco fallisce
// sempre, con o senza estensione. Copiando in streaming jar-to-jar
// (nessun file intermedio sul filesystem) il problema semplicemente non
// si presenta: i byte di "aux.class" finiscono dritti nel jar di uscita,
// senza mai passare per un file "aux.class" reale su Windows.
public class StripMetaInf {

    public static void main(String[] args) throws Exception {

        if (args.length < 1) {
            System.out.println("Uso: java StripMetaInf <percorso.jar>");
            System.exit(1);
        }

        File input = new File(args[0]);

        if (!input.isFile()) {
            System.out.println("File non trovato: " + input.getAbsolutePath());
            System.exit(1);
        }

        String outName = input.getName().replaceFirst("(?i)\\.jar$", "") + "-noMetaInf.jar";
        File output = new File(input.getParentFile(), outName);

        int copied = 0;
        int skipped = 0;

        try (ZipInputStream zin = new ZipInputStream(new BufferedInputStream(new FileInputStream(input)));
             ZipOutputStream zout = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(output)))) {

            ZipEntry entry;
            byte[] buffer = new byte[8192];

            while ((entry = zin.getNextEntry()) != null) {

                String name = entry.getName();

                if (name.equals("META-INF") || name.startsWith("META-INF/")) {
                    skipped++;
                    continue;
                }

                ZipEntry newEntry = new ZipEntry(name);
                zout.putNextEntry(newEntry);

                int read;
                while ((read = zin.read(buffer)) != -1) {
                    zout.write(buffer, 0, read);
                }

                zout.closeEntry();
                copied++;
            }
        }

        System.out.println("Fatto.");
        System.out.println("Entry copiate: " + copied);
        System.out.println("Entry META-INF rimosse: " + skipped);
        System.out.println("Jar di uscita: " + output.getAbsolutePath());
    }
}
