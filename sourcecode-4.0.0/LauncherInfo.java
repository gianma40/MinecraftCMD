/** Versione del launcher e repository GitHub da cui controllare gli aggiornamenti. */
public final class LauncherInfo {
    private LauncherInfo() { }

    /** Versione corrente: cambiala a ogni release (deve essere confrontabile con i tag di GitHub, es. "3.2" o "v3.2"). */
    public static final String VERSION = "3.2";

    /**
     * Repository GitHub nel formato "utente/repo" (es. "mioutente/MinecraftCMD").
     * Finche' e' vuoto il controllo aggiornamenti e' disattivato.
     */
    public static final String GITHUB_REPO = "";
}
