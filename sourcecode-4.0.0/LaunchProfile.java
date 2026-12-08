import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Costruisce mainClass + argomenti JVM/gioco leggendoli dal version json gia'
 * "fuso" con il parent (inheritsFrom), come fa il launcher ufficiale.
 *
 * Serve ai mod loader che NON si avviano con il vecchio MinecraftAppletWrapper:
 *  - Forge/NeoForge moderni: mainClass BootstrapLauncher + module path (-p),
 *    --add-opens, --launchTarget, ecc. sono tutti nel json;
 *  - Forge legacy (&lt;= 1.12.2): LaunchWrapper + "minecraftArguments";
 *  - Quilt e qualunque altro profilo con una sua mainClass.
 *
 * I segnaposto ${...} vengono sostituiti DOPO aver separato gli argomenti,
 * cosi' un percorso con spazi (es. "C:\Users\Mario Rossi") resta un unico argomento.
 */
public final class LaunchProfile {

    public final String mainClass;
    public final List<String> jvmArgs = new ArrayList<>();
    public final List<String> gameArgs = new ArrayList<>();

    private LaunchProfile(String mainClass) {
        this.mainClass = mainClass;
    }

    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^}]*)}");

    /** Feature che dichiariamo al launcher (per le regole "features" degli argomenti). */
    private static final Map<String, Boolean> FEATURES = new HashMap<>();
    static {
        FEATURES.put("has_custom_resolution", true);
        FEATURES.put("is_demo_user", false);
        FEATURES.put("has_quick_plays_support", false);
        FEATURES.put("is_quick_play_singleplayer", false);
        FEATURES.put("is_quick_play_multiplayer", false);
        FEATURES.put("is_quick_play_realms", false);
    }

    /**
     * True se il profilo parte in modalita' modulare (BootstrapLauncher / module path).
     * In quel caso il client patchato e' una LIBRERIA generata dall'installer del loader
     * e il jar vanilla NON va messo nel classpath (andrebbe in conflitto).
     */
    public static boolean isModular(Map<String, Object> json) {
        String main = MinimalJson.asString(json.get("mainClass"));
        if (main != null && main.toLowerCase().contains("bootstraplauncher")) return true;
        for (Object o : MinimalJson.asList(MinimalJson.asMap(json.get("arguments")).get("jvm"))) {
            if (o instanceof String) {
                String s = (String) o;
                if (s.equals("-p") || s.equals("--module-path")) return true;
            }
        }
        // Il client patchato generato dall'installer e' una libreria con classifier "client"
        // (es. net.minecraftforge:forge:1.20.1-47.2.0:client). Nel Forge legacy, invece, il jar
        // "forge" non ha classifier "client" e il jar vanilla serve eccome.
        for (Object o : MinimalJson.asList(json.get("libraries"))) {
            String name = MinimalJson.asString(MinimalJson.asMap(o).get("name"));
            if (name == null) continue;
            String[] p = name.split("@")[0].split(":");
            if (p.length >= 4 && p[3].equals("client")
                    && (p[0].startsWith("net.minecraftforge") || p[0].startsWith("net.neoforged"))) {
                return true;
            }
        }
        return false;
    }

    public static LaunchProfile build(Map<String, Object> json, Map<String, String> vars,
                                      LibraryManager.Logger logger) {
        String main = MinimalJson.asString(json.get("mainClass"));
        LaunchProfile profile = new LaunchProfile(main);

        Map<String, Object> arguments = MinimalJson.asMap(json.get("arguments"));
        if (!arguments.isEmpty()) {
            expand(MinimalJson.asList(arguments.get("jvm")), vars, profile.jvmArgs, logger);
            expand(MinimalJson.asList(arguments.get("game")), vars, profile.gameArgs, logger);
        } else {
            // Formato legacy: una sola stringa con gli argomenti di gioco.
            String legacy = MinimalJson.asString(json.get("minecraftArguments"));
            if (legacy != null) {
                for (String token : legacy.trim().split("\\s+")) {
                    if (!token.isEmpty()) profile.gameArgs.add(substitute(token, vars, logger));
                }
            }
        }
        return profile;
    }

    private static void expand(List<Object> raw, Map<String, String> vars, List<String> out,
                               LibraryManager.Logger logger) {
        for (Object o : raw) {
            if (o instanceof String) {
                out.add(substitute((String) o, vars, logger));
            } else if (o instanceof Map) {
                Map<String, Object> entry = MinimalJson.asMap(o);
                if (!rulesAllow(MinimalJson.asList(entry.get("rules")))) continue;
                Object value = entry.get("value");
                if (value instanceof String) {
                    out.add(substitute((String) value, vars, logger));
                } else {
                    for (Object v : MinimalJson.asList(value)) {
                        if (v instanceof String) out.add(substitute((String) v, vars, logger));
                    }
                }
            }
        }
    }

    private static String substitute(String s, Map<String, String> vars, LibraryManager.Logger logger) {
        Matcher m = PLACEHOLDER.matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String value = vars.get(m.group(1));
            if (value == null) {
                logger.log("ATTENZIONE: segnaposto sconosciuto nel profilo: ${" + m.group(1) + "}");
                value = "";
            }
            m.appendReplacement(sb, Matcher.quoteReplacement(value));
        }
        m.appendTail(sb);
        return sb.toString();
    }

    // ================= REGOLE (os / features) =================

    private static boolean rulesAllow(List<Object> rules) {
        if (rules.isEmpty()) return true;
        boolean allowed = false;
        for (Object rObj : rules) {
            Map<String, Object> rule = MinimalJson.asMap(rObj);
            boolean allowAction = "allow".equals(MinimalJson.asString(rule.get("action")));
            if (osMatches(MinimalJson.asMap(rule.get("os"))) && featuresMatch(MinimalJson.asMap(rule.get("features")))) {
                allowed = allowAction;
            }
        }
        return allowed;
    }

    private static boolean featuresMatch(Map<String, Object> required) {
        for (Map.Entry<String, Object> e : required.entrySet()) {
            boolean want = Boolean.TRUE.equals(e.getValue());
            boolean have = Boolean.TRUE.equals(FEATURES.get(e.getKey()));
            if (want != have) return false;
        }
        return true;
    }

    private static boolean osMatches(Map<String, Object> os) {
        if (os.isEmpty()) return true;

        String name = MinimalJson.asString(os.get("name"));
        if (name != null && !name.equals(currentOsKey())) return false;

        String arch = MinimalJson.asString(os.get("arch"));
        if (arch != null) {
            boolean is64 = System.getProperty("os.arch").contains("64");
            if (arch.equals("x86") ? is64 : !System.getProperty("os.arch").contains(arch)) return false;
        }

        String version = MinimalJson.asString(os.get("version"));
        if (version != null) {
            try {
                if (!Pattern.compile(version).matcher(System.getProperty("os.version")).find()) return false;
            } catch (Exception ignored) {
            }
        }
        return true;
    }

    private static String currentOsKey() {
        String os = System.getProperty("os.name").toLowerCase();
        if (os.contains("win")) return "windows";
        if (os.contains("mac") || os.contains("darwin")) return "osx";
        return "linux";
    }
}
