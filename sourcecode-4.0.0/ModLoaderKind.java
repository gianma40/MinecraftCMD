import java.io.File;

/**
 * Famiglia di mod loader di una versione installata (riconosciuta dal nome
 * della cartella/jar in versions/). Serve a tre cose:
 *  - raggruppare le versioni nel menu (Vanilla / Fabric / Forge / ...);
 *  - decidere dove stanno le mod (vedi {@link #sharesGameDir()});
 *  - scegliere il nome della "istanza" di gioco per i loader che ne hanno una.
 */
public enum ModLoaderKind {
    VANILLA("verGroupVanilla"),
    FABRIC("verGroupFabric"),
    FORGE("verGroupForge"),
    NEOFORGE("verGroupNeoForge"),
    QUILT("verGroupQuilt"),
    /** Profili che non riconosciamo (es. OptiFine standalone, LiteLoader...). */
    OTHER("verGroupOther");

    /** Chiave del dizionario i18n per l'intestazione del gruppo. */
    public final String groupKey;

    ModLoaderKind(String groupKey) {
        this.groupKey = groupKey;
    }

    /** Accetta sia "1.21.1-forge-52.0.0.jar" sia "1.21.1-forge-52.0.0". */
    public static ModLoaderKind detect(String versionIdOrJar) {
        if (versionIdOrJar == null) return VANILLA;
        String n = versionIdOrJar.replaceFirst("(?i)\\.jar$", "").toLowerCase();
        // L'ordine conta: "neoforge" contiene "forge".
        if (n.contains("neoforge")) return NEOFORGE;
        if (n.contains("quilt")) return QUILT;
        if (n.contains("fabric")) return FABRIC;
        if (n.contains("forge")) return FORGE;
        if (n.contains("optifine") || n.contains("liteloader")) return OTHER;
        return VANILLA;
    }

    /**
     * Vanilla e Fabric continuano a usare la cartella di gioco condivisa
     * (mods/ nella radice, come prima). Gli altri loader hanno una cartella
     * di istanza propria: mod Forge e mod Fabric NON sono compatibili, e con una
     * mods/ unica ogni avvio di Forge si romperebbe sulle mod Fabric (e viceversa).
     */
    public boolean sharesGameDir() {
        return this == VANILLA || this == FABRIC;
    }

    /** Cartella di istanza: gameDir/instances/&lt;idVersione&gt;. */
    public static File instanceDir(String gameDir, String versionId) {
        String id = versionId.replaceFirst("(?i)\\.jar$", "");
        return new File(new File(gameDir, "instances"), id);
    }

    /** Cartella "radice" in cui il gioco cerca mods/, saves/, ecc. per questa versione. */
    public static File gameDirFor(String gameDir, String versionIdOrJar) {
        if (detect(versionIdOrJar).sharesGameDir()) return new File(gameDir);
        return instanceDir(gameDir, versionIdOrJar);
    }
}
