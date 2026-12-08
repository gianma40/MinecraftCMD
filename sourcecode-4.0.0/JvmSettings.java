import java.util.ArrayList;
import java.util.List;

/** RAM e argomenti JVM del gioco. */
public final class JvmSettings {
    private JvmSettings() { }

    public static final int MIN_MB = 512;
    public static final int STEP_MB = 256;

    /** Argomenti consigliati per il client (G1GC regolato per ridurre i micro-scatti). */
    public static final String PRESET_PERFORMANCE =
            "-XX:+UnlockExperimentalVMOptions -XX:+UseG1GC -XX:+ParallelRefProcEnabled "
                    + "-XX:MaxGCPauseMillis=200 -XX:+DisableExplicitGC -XX:G1NewSizePercent=20 "
                    + "-XX:G1ReservePercent=20 -XX:G1HeapRegionSize=16M";

    /** RAM fisica in MB, 0 se non rilevabile (via reflection: com.sun.management non e' API pubblica). */
    public static long totalRamMb() {
        try {
            Object bean = java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            Class<?> iface = Class.forName("com.sun.management.OperatingSystemMXBean");
            if (iface.isInstance(bean)) {
                Object v = iface.getMethod("getTotalPhysicalMemorySize").invoke(bean);
                return ((Number) v).longValue() / (1024 * 1024);
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    /** Massimo ragionevole per lo slider: la RAM fisica meno 1 GB per il sistema, al massimo 32 GB. */
    public static int maxMb() {
        long total = totalRamMb();
        if (total <= 0) return 8192;
        long max = Math.min(32768, total - 1024);
        max = max / STEP_MB * STEP_MB;
        return (int) Math.max(1024, max);
    }

    /** Valore di partenza consigliato: un quarto della RAM, tra 2 e 4 GB. */
    public static int recommendedMb() {
        long total = totalRamMb();
        long v = total <= 0 ? 2048 : total / 4;
        v = Math.max(2048, Math.min(4096, v));
        return (int) (v / STEP_MB * STEP_MB);
    }

    /** Spezza una riga di argomenti rispettando le virgolette doppie. */
    public static List<String> splitArgs(String s) {
        List<String> out = new ArrayList<>();
        if (s == null) return out;
        StringBuilder cur = new StringBuilder();
        boolean inQuote = false;
        boolean any = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"') {
                inQuote = !inQuote;
                any = true;
            } else if (Character.isWhitespace(c) && !inQuote) {
                if (cur.length() > 0 || any) out.add(cur.toString());
                cur.setLength(0);
                any = false;
            } else {
                cur.append(c);
            }
        }
        if (cur.length() > 0 || any) out.add(cur.toString());
        return out;
    }

    /**
     * Argomenti JVM da aggiungere al comando: -Xmx (se memoryMb &gt; 0) piu' gli argomenti liberi.
     * Gli argomenti liberi che impostano la memoria (-Xmx/-Xms) hanno la precedenza sul campo memoria.
     */
    public static List<String> buildArgs(int memoryMb, String extra) {
        List<String> custom = splitArgs(extra);
        boolean customXmx = false;
        for (String a : custom) if (a.startsWith("-Xmx")) customXmx = true;
        List<String> out = new ArrayList<>();
        if (memoryMb > 0 && !customXmx) {
            out.add("-Xmx" + memoryMb + "M");
            out.add("-Xms" + Math.min(memoryMb, 512) + "M");
        }
        out.addAll(custom);
        return out;
    }
}
