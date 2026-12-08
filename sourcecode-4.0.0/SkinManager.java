import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Enumeration;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import javax.imageio.ImageIO;

/**
 * Applica una skin personalizzata al posto di quella di default
 * (Steve/Alex), per un avvio offline come questo. NESSUNA rete e' mai
 * coinvolta: qui sovrascriviamo/affianchiamo semplicemente gli stessi file
 * locali che il gioco userebbe comunque come skin "di riserva" quando non
 * riesce a scaricarne una vera da un account Mojang - che e' esattamente
 * cio' che succede con un avvio offline con uuid finto (vedi
 * MinecraftAppletWrapper): il client prova a contattare Mojang, fallisce
 * (o il profilo non esiste), e mostra il default. Noi facciamo in modo che
 * quel "default" sia la skin scelta dall'utente.
 *
 * Due strategie, scelte in base all'era della versione:
 *
 *  - Versioni CON asset index (1.6+, quelle gestite da AssetManager): la
 *    skin di default vive come oggetto hashato in
 *    assets/objects/&lt;hh&gt;/&lt;hash&gt;. La sovrascriviamo direttamente li',
 *    per tutti i path noti (steve.png pre-1.8, wide/slim dalla 1.8): ad
 *    ogni lancio AssetManager verifica/riscarica prima l'originale (hash
 *    SHA1), e noi sostituiamo subito dopo - quindi il gioco trova sempre
 *    la versione personalizzata, indipendentemente da cosa succedeva la
 *    volta precedente.
 *
 *  - Versioni SENZA asset index (pre-1.6: classic/indev/infdev/alpha/beta):
 *    la skin e' un file dentro il jar stesso ("char.png" in root per
 *    classic/indev/infdev, "mob/char.png" per alpha/beta/1.0-1.5.x - nomi
 *    verificati sui jar effettivamente presenti in versions/). Non
 *    tocchiamo il jar originale (comprometterebbe anche l'hash SHA256 usato
 *    da MinecraftCMDLauncherGUI per il rilevamento OpenGL legacy): creiamo
 *    invece una piccola cartella con lo stesso nome file, da anteporre al
 *    jar nel classpath. Il classloader Java risolve le risorse
 *    nell'ordine del classpath: la nostra copia viene trovata per prima,
 *    quella dentro il jar resta intatta e non viene mai toccata.
 *
 *  - Jar RubyDung (versioni rd-, "pre-classic"): questi jar NON sono
 *    Minecraft, ma il motore del gioco mai pubblicato di Notch su cui
 *    Minecraft e' stato costruito (MinecraftCMDLauncherGUI.findRubyDungClass
 *    li rileva gia' cercando "RubyDung.class" nel jar, per lanciarli senza
 *    applet). Anche quando contengono un file "char.png"/"mob/char.png",
 *    quel file NON usa il formato skin 64x32 standard di Minecraft: il
 *    layout UV e' quello di un prototipo precedente a quel formato.
 *    Scriverci sopra una skin convertita al formato standard produce byte
 *    "giusti" nel posto giusto ma letti con UV sbagliate: il personaggio
 *    appare distorto/spezzato a schermo. Per questo qui saltiamo del tutto
 *    l'override per i jar RubyDung, loggando il motivo invece di applicare
 *    una skin rotta.
 */
public final class SkinManager {

    /**
     * Percorsi noti (asset index) della skin di default. Il primo e'
     * quello usato dalle versioni 1.6/1.7 (formato storico 64x32); gli
     * altri due sono il formato "doppio modello" introdotto con la 1.8
     * (formato 64x64). Sovrascriviamo tutti quelli presenti nell'indice
     * della versione corrente: cosi' la skin scelta appare qualunque sia
     * il modello (wide/slim) che il client decide di usare per il nostro
     * uuid finto.
     */
    private static final String[] ASSET_SKIN_PATHS = {
            "minecraft/textures/entity/steve.png",
            "minecraft/textures/entity/player/wide/steve.png",
            "minecraft/textures/entity/player/slim/alex.png"
    };

    /** Nomi/percorsi noti della skin dentro i jar pre-1.6 (senza asset index). */
    private static final String[] LEGACY_JAR_SKIN_ENTRIES = {
            "char.png",
            "mob/char.png"
    };

    private final String gameDir;
    private final LibraryManager.Logger logger;

    public SkinManager(String gameDir, LibraryManager.Logger logger) {
        this.gameDir = gameDir;
        this.logger = logger;
    }

    /**
     * Sovrascrive la/le skin di default dentro assets/objects (e, per gli
     * indici "legacy"/virtual, anche la copia leggibile in assets/virtual)
     * con la skin scelta dall'utente. Va chiamato DOPO AssetManager.resolve(...),
     * cosi' i file originali sono gia' stati scaricati/verificati e possiamo
     * sovrascriverli in sicurezza. Non fa nulla (silenziosamente, con solo
     * un log informativo) se la versione non ha un asset index scaricato
     * (versioni troppo vecchie: se ne occupa prepareLegacyOverrideDir).
     */
    public void applyToAssets(File skinFile, AssetManager.Result assetsResult) {
        if (skinFile == null || assetsResult == null) return;

        File indexFile = new File(new File(assetsResult.assetsDir, "indexes"),
                assetsResult.assetIndexId + ".json");

        if (!indexFile.isFile()) {
            logger.log("Skin: nessun asset index per questa versione, salto la skin sugli asset "
                    + "(verra' comunque tentata la skin via classpath per le versioni piu' vecchie).");
            return;
        }

        Map<String, Object> assetIndexJson;
        try {
            String text = new String(Files.readAllBytes(indexFile.toPath()), StandardCharsets.UTF_8);
            assetIndexJson = MinimalJson.parseObject(text);
        } catch (Exception e) {
            logger.log("Skin: impossibile leggere l'asset index (" + e.getMessage() + "), skin non applicata.");
            return;
        }

        Map<String, Object> objects = MinimalJson.asMap(assetIndexJson.get("objects"));

        boolean mapToResources = Boolean.TRUE.equals(assetIndexJson.get("map_to_resources"));
        boolean virtual = Boolean.TRUE.equals(assetIndexJson.get("virtual")) || mapToResources;
        File virtualDir = virtual
                ? new File(new File(assetsResult.assetsDir, "virtual"), assetsResult.assetIndexId)
                : null;

        int applied = 0;

        for (String resourceName : ASSET_SKIN_PATHS) {
            Map<String, Object> obj = MinimalJson.asMap(objects.get(resourceName));
            String hash = MinimalJson.asString(obj.get("hash"));
            if (hash == null || hash.length() < 2) {
                continue;
            }

            File objFile = new File(new File(assetsResult.assetsDir, "objects"),
                    hash.substring(0, 2) + File.separator + hash);

            try {
                boolean legacyFormat = resourceName.equals("minecraft/textures/entity/steve.png");
                byte[] converted = convertSkin(skinFile, 64, legacyFormat ? 32 : 64);

                File parent = objFile.getParentFile();
                if (parent != null) parent.mkdirs();
                Files.write(objFile.toPath(), converted);
                applied++;

                if (virtualDir != null) {
                    File virtualCopy = new File(virtualDir, resourceName.replace('/', File.separatorChar));
                    File vParent = virtualCopy.getParentFile();
                    if (vParent != null) vParent.mkdirs();
                    Files.write(virtualCopy.toPath(), converted);
                }
            } catch (IOException e) {
                logger.log("Skin: impossibile scrivere \"" + resourceName + "\": " + e.getMessage());
            }
        }

        if (applied > 0) {
            logger.log("Skin personalizzata applicata (" + applied + " texture sostituite negli asset).");
        } else {
            logger.log("Skin: questa versione non referenzia nessuno dei percorsi di skin noti "
                    + "nell'asset index, skin non applicata sugli asset.");
        }
    }

    /**
     * Prepara la cartella di override per le versioni SENZA asset index
     * (pre-1.6, dove la skin di default e' un file dentro il jar). Ritorna
     * la cartella da anteporre al classpath, o null se non c'e' nessuna
     * skin da applicare, se la versione e' un jar RubyDung (vedi classe)
     * o in caso di errore. Non modifica mai il jar originale della versione.
     *
     * @param jarFile il jar della versione, usato SOLO per riconoscere i
     *                 jar RubyDung e saltare l'override in quel caso; puo'
     *                 essere null (in quel caso il controllo viene saltato).
     */
    public File prepareLegacyOverrideDir(File skinFile, String versionName, File jarFile) {
        if (skinFile == null) return null;

        if (jarFile != null && isRubyDungJar(jarFile)) {
            logger.log("Skin: questa versione usa il motore RubyDung (pre-classic), che non ha il formato "
                    + "skin standard di Minecraft; la skin personalizzata non viene applicata per evitare "
                    + "un personaggio distorto.");
            return null;
        }

        File overrideDir = new File(new File(gameDir, ".skin-override"), sanitizeForPath(versionName));
        overrideDir.mkdirs();

        try {
            // Formato storico: 64x32, un solo layer. La conversione da uno
            // skin moderno (64x64) e' un ridimensionamento semplice, non
            // una vera rimappatura UV: per skin gia' in formato 64x32 il
            // risultato e' esatto, per skin 64x64 e' un'approssimazione
            // (potrebbe non allinearsi perfettamente su braccia/gambe).
            byte[] converted = convertSkin(skinFile, 64, 32);

            for (String entry : LEGACY_JAR_SKIN_ENTRIES) {
                File dest = new File(overrideDir, entry.replace('/', File.separatorChar));
                File parent = dest.getParentFile();
                if (parent != null) parent.mkdirs();
                Files.write(dest.toPath(), converted);
            }

            logger.log("Skin personalizzata pronta per questa versione (formato storico 64x32, "
                    + "conversione automatica se necessaria).");
            return overrideDir;
        } catch (IOException e) {
            logger.log("Skin: impossibile preparare la skin per questa versione: " + e.getMessage());
            return null;
        }
    }

    private String sanitizeForPath(String s) {
        return s == null ? "unknown" : s.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    /**
     * Stessa logica di rilevamento usata da MinecraftCMDLauncherGUI.findRubyDungClass:
     * un jar e' "RubyDung" se contiene da qualche parte un file chiamato
     * esattamente "RubyDung.class", a prescindere dal package. Duplicata qui
     * (invece di dipendere dalla GUI) perche' SkinManager deve restare
     * utilizzabile da solo; la query e' innocua da ripetere (jar gia' in
     * cache locale, nessuna rete coinvolta).
     */
    private boolean isRubyDungJar(File jarFile) {
        if (jarFile == null || !jarFile.isFile()) return false;

        try (ZipFile zip = new ZipFile(jarFile)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (entry.isDirectory()) continue;
                String name = entry.getName();
                String simpleName = name.substring(name.lastIndexOf('/') + 1);
                if (simpleName.equals("RubyDung.class")) {
                    return true;
                }
            }
        } catch (IOException e) {
            logger.log("Skin: impossibile leggere il jar per riconoscere il motore (" + e.getMessage() + ").");
        }
        return false;
    }

    /** Ridimensiona (se necessario) la skin scelta alla dimensione attesa e la riserializza come PNG. */
    private byte[] convertSkin(File skinFile, int width, int height) throws IOException {
        BufferedImage src = ImageIO.read(skinFile);
        if (src == null) {
            throw new IOException("file immagine non valido: " + skinFile.getName());
        }

        BufferedImage out;
        if (src.getWidth() == width && src.getHeight() == height) {
            out = src;
        } else {
            out = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
            Graphics2D g = out.createGraphics();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            g.drawImage(src, 0, 0, width, height, null);
            g.dispose();
        }

        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        ImageIO.write(out, "png", bos);
        return bos.toByteArray();
    }

    // =====================================================================================
    // VERSIONI MODERNE (1.8+): la skin si applica con un RESOURCE PACK
    // =====================================================================================
    //
    // Perche' non basta toccare gli asset: nelle versioni moderne le skin di default
    // (textures/entity/player/wide|slim/steve.png, alex.png, ...) stanno DENTRO il jar del
    // client, non nell'asset index. Sovrascrivere gli oggetti dell'indice cambia solo cio' che
    // l'indice contiene davvero (le immagini del menu Realms!), non il personaggio in gioco.
    //
    // Soluzione: un piccolo resource pack che rimpiazza TUTTE le skin di default con quella
    // scelta, attivato scrivendolo in options.txt. Funziona con Vanilla, Fabric, Forge, NeoForge...
    // Il modello delle braccia (classico/slim) lo decide il gioco in base all'UUID del giocatore.

    public static final String PACK_FILE = "LauncherSkin.zip";

    private static final String[] DEFAULT_SKIN_NAMES = {
            "alex", "ari", "efe", "kai", "makena", "noor", "steve", "sunny", "zuri"};

    /** True se per questa versione si usa il resource pack (1.8+ e snapshot/nuove numerazioni). */
    public static boolean usesResourcePack(String mcId) {
        if (mcId == null) return false;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^1\\.(\\d+)").matcher(mcId);
        if (m.find()) return Integer.parseInt(m.group(1)) >= 8;
        // snapshot (24w14a) e nuova numerazione (26.1): sono tutte moderne
        return mcId.matches("^\\d{2}(w\\d+.*|\\.\\d+.*)");
    }

    /**
     * Crea (skinFile != null) o rimuove (skinFile == null) il resource pack della skin nella
     * cartella di gioco indicata e lo attiva/disattiva in options.txt.
     */
    public void syncResourcePack(File skinFile, File gameDirForVersion, String mcId, File vanillaJar) {
        File packsDir = new File(gameDirForVersion, "resourcepacks");
        File options = new File(gameDirForVersion, "options.txt");
        File pack = new File(packsDir, PACK_FILE);

        boolean newStyleIds = packIdsHavePrefix(mcId);   // 1.13+: "file/Nome.zip", prima: "Nome.zip"
        String packId = newStyleIds ? "file/" + PACK_FILE : PACK_FILE;

        try {
            if (skinFile == null) {
                if (pack.isFile()) Files.delete(pack.toPath());
                if (options.isFile()) updateOptions(options, packId, false, newStyleIds, false);
                return;
            }

            BufferedImage raw = ImageIO.read(skinFile);
            if (raw == null) throw new IOException("immagine non valida");
            byte[] png = pngBytes(toModernFormat(raw));

            int format = resourcePackFormat(vanillaJar, mcId);
            packsDir.mkdirs();
            writePack(pack, png, format);
            // Solo se NON conosciamo il formato (pack dichiarato "1", quindi incompatibile) il pack va
            // elencato tra gli "incompatibili accettati". Se e' compatibile NON va elencato: il gioco,
            // trovando un pack compatibile in quella lista, lo toglie dalla lista ma lo lascia
            // disattivato per quell'avvio (e noi lo rimetteremmo a ogni lancio: pack mai attivo).
            updateOptions(options, packId, true, newStyleIds, format <= 0);
            warnDisabledModelParts(options);
            logger.log("Skin applicata come resource pack (" + PACK_FILE + ", pack format "
                    + (format > 0 ? format : "sconosciuto") + ").");
        } catch (Exception e) {
            logger.log("Skin: impossibile creare il resource pack: " + e.getMessage());
        }
    }

    /**
     * Il secondo livello della skin (cappello, giacca, maniche, pantaloni) in gioco si vede solo se
     * le rispettive parti sono attive in "Personalizzazione skin" (modelPart_* in options.txt).
     * Se non lo sono, la skin sembra "senza accessori" anche se il pack e' corretto: lo diciamo nel log.
     */
    private void warnDisabledModelParts(File options) {
        try {
            if (!options.isFile()) return;
            StringBuilder off = new StringBuilder();
            for (String line : Files.readAllLines(options.toPath(), StandardCharsets.UTF_8)) {
                if (line.startsWith("modelPart_") && line.trim().endsWith(":false")) {
                    String part = line.substring("modelPart_".length(), line.indexOf(':'));
                    if (!part.equals("cape")) {
                        if (off.length() > 0) off.append(", ");
                        off.append(part);
                    }
                }
            }
            if (off.length() > 0) {
                logger.log("ATTENZIONE: in options.txt queste parti della skin sono DISATTIVATE e in gioco non si vedranno: "
                        + off + ". Attivale in Opzioni > Personalizzazione skin.");
            }
        } catch (Exception ignored) {
            // solo un avviso
        }
    }

    private static boolean packIdsHavePrefix(String mcId) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^1\\.(\\d+)").matcher(mcId == null ? "" : mcId);
        return !m.find() || Integer.parseInt(m.group(1)) >= 13;
    }

    private void writePack(File pack, byte[] png, int format) throws IOException {
        String meta;
        if (format >= 65) {
            // dalla 1.21.9 si dichiara l'intervallo min/max
            meta = "{\"pack\":{\"description\":\"Skin del launcher\",\"min_format\":" + format
                    + ",\"max_format\":" + format + "}}";
        } else {
            meta = "{\"pack\":{\"description\":\"Skin del launcher\",\"pack_format\":" + (format > 0 ? format : 1) + "}}";
        }

        File tmp = new File(pack.getAbsolutePath() + ".part");
        try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(Files.newOutputStream(tmp.toPath()))) {
            put(z, "pack.mcmeta", meta.getBytes(StandardCharsets.UTF_8));
            // versioni fino alla 1.19.x
            put(z, "assets/minecraft/textures/entity/steve.png", png);
            put(z, "assets/minecraft/textures/entity/alex.png", png);
            // dalla 1.20.2: nove skin di default, in due modelli
            for (String name : DEFAULT_SKIN_NAMES) {
                put(z, "assets/minecraft/textures/entity/player/wide/" + name + ".png", png);
                put(z, "assets/minecraft/textures/entity/player/slim/" + name + ".png", png);
            }
        }
        Files.move(tmp.toPath(), pack.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    private static void put(java.util.zip.ZipOutputStream z, String name, byte[] data) throws IOException {
        z.putNextEntry(new ZipEntry(name));
        z.write(data);
        z.closeEntry();
    }

    /** pack format delle risorse, letto da version.json dentro il jar; 0 se non determinabile. */
    private int resourcePackFormat(File vanillaJar, String mcId) {
        if (vanillaJar != null && vanillaJar.isFile()) {
            try (ZipFile zip = new ZipFile(vanillaJar)) {
                ZipEntry e = zip.getEntry("version.json");
                if (e != null) {
                    String text = new String(readAll(zip.getInputStream(e)), StandardCharsets.UTF_8);
                    Map<String, Object> pv = MinimalJson.asMap(MinimalJson.parseObject(text).get("pack_version"));
                    Object r = pv.get("resource_major");
                    if (!(r instanceof Number)) r = pv.get("resource");
                    if (r instanceof Number) return ((Number) r).intValue();
                }
            } catch (Exception ignored) {
            }
        }
        // jar vecchi senza version.json: tabella delle versioni storiche
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^1\\.(\\d+)").matcher(mcId == null ? "" : mcId);
        if (m.find()) {
            int minor = Integer.parseInt(m.group(1));
            if (minor <= 8) return 1;
            if (minor <= 10) return 2;
            if (minor <= 12) return 3;
            if (minor <= 14) return 4;
        }
        return 0;
    }

    private static byte[] readAll(java.io.InputStream in) throws IOException {
        try (java.io.InputStream i = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = i.read(buf)) != -1) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    /**
     * Aggiunge/toglie il pack da "resourcePacks" e "incompatibleResourcePacks" in options.txt,
     * lasciando intatto tutto il resto del file. Il pack va in fondo alla lista (priorita' massima).
     */
    private void updateOptions(File options, String packId, boolean add, boolean newStyleIds,
                               boolean markIncompatible) throws IOException {
        java.util.List<String> lines = options.isFile()
                ? new java.util.ArrayList<>(Files.readAllLines(options.toPath(), StandardCharsets.UTF_8))
                : new java.util.ArrayList<>();

        boolean sawPacks = false;
        boolean sawIncompat = false;
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            if (line.startsWith("resourcePacks:")) {
                lines.set(i, "resourcePacks:" + editList(line.substring("resourcePacks:".length()), packId, add, true));
                sawPacks = true;
            } else if (line.startsWith("incompatibleResourcePacks:")) {
                lines.set(i, "incompatibleResourcePacks:"
                        + editList(line.substring("incompatibleResourcePacks:".length()), packId,
                                add && markIncompatible, false));
                sawIncompat = true;
            }
        }
        if (add && !sawPacks) {
            lines.add(newStyleIds ? "resourcePacks:[\"vanilla\",\"" + packId + "\"]" : "resourcePacks:[\"" + packId + "\"]");
        }
        if (add && markIncompatible && !sawIncompat) {
            lines.add("incompatibleResourcePacks:[\"" + packId + "\"]");
        }
        Files.write(options.toPath(), lines, StandardCharsets.UTF_8);
    }

    private static String editList(String jsonArray, String id, boolean add, boolean append) {
        java.util.List<String> items = new java.util.ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"((?:[^\"\\\\]|\\\\.)*)\"").matcher(jsonArray);
        while (m.find()) items.add(m.group(1));
        items.remove(id);
        if (add) items.add(id);
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(items.get(i)).append('"');
        }
        return sb.append(']').toString();
    }

    private static byte[] pngBytes(BufferedImage img) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    // ---- formato skin ----

    /**
     * Porta qualunque skin a 64x64 ARGB. Le skin vecchie 64x32 vengono convertite come fa il gioco
     * (gamba e braccio destri specchiati su quelli sinistri).
     */
    public static BufferedImage toModernFormat(BufferedImage src) {
        BufferedImage out = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(src, 0, 0, 64, src.getHeight() == 32 ? 32 : 64, null);
        g.dispose();
        if (src.getHeight() <= 32) {
            int[][] r = {
                    {4, 16, 16, 32, 4, 4}, {8, 16, 16, 32, 4, 4}, {0, 20, 24, 32, 4, 12},
                    {4, 20, 16, 32, 4, 12}, {8, 20, 8, 32, 4, 12}, {12, 20, 16, 32, 4, 12},
                    {44, 16, -8, 32, 4, 4}, {48, 16, -8, 32, 4, 4}, {40, 20, 0, 32, 4, 12},
                    {44, 20, -8, 32, 4, 12}, {48, 20, -16, 32, 4, 12}, {52, 20, -8, 32, 4, 12}};
            for (int[] a : r) copyRectFlipped(out, a[0], a[1], a[2], a[3], a[4], a[5]);
        }
        return out;
    }

    private static void copyRectFlipped(BufferedImage img, int x, int y, int xOff, int yOff, int w, int h) {
        for (int i = 0; i < h; i++) {
            for (int j = 0; j < w; j++) {
                int argb = img.getRGB(x + (w - 1 - j), y + i);
                img.setRGB(x + xOff + j, y + yOff + i, argb);
            }
        }
    }

    /** Modello slim (braccia da 3px) se le colonne extra delle braccia sono trasparenti. */
    public static boolean isSlim(BufferedImage skin64) {
        if (skin64.getWidth() < 64 || skin64.getHeight() < 64) return false;
        return (skin64.getRGB(55, 20) >>> 24) == 0 && (skin64.getRGB(47, 20) >>> 24) == 0;
    }
}
