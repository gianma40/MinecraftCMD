import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/** Un profilo: versione scelta e impostazioni di avvio che l'utente vuole tenere insieme. */
public final class LauncherProfile {
    public String id = UUID.randomUUID().toString();
    public String name = "Default";
    /** Nome del file in versions/ (es. "1.21.1-fabric-0.16.5.jar"). */
    public String version = "";
    public String username = "Player";
    public String skin = "";
    public boolean autoJava = true;
    public String javaPath = "";
    public int width = 854;
    public int height = 480;
    public boolean resizable = false;
    /** RAM massima in MB, 0 = lascia decidere alla JVM. */
    public int memoryMb = 0;
    public String jvmArgs = "";
    /** Se non vuota, il profilo usa una cartella di gioco propria: instances/&lt;nome&gt;. */
    public String instance = "";
    /** "offline" oppure "microsoft". */
    public String account = "offline";

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("name", name);
        m.put("version", version);
        m.put("username", username);
        m.put("skin", skin);
        m.put("autoJava", autoJava);
        m.put("javaPath", javaPath);
        m.put("width", width);
        m.put("height", height);
        m.put("resizable", resizable);
        m.put("memoryMb", memoryMb);
        m.put("jvmArgs", jvmArgs);
        m.put("instance", instance);
        m.put("account", account);
        return m;
    }

    public static LauncherProfile fromMap(Map<String, Object> m) {
        LauncherProfile p = new LauncherProfile();
        p.id = str(m, "id", p.id);
        p.name = str(m, "name", p.name);
        p.version = str(m, "version", p.version);
        p.username = str(m, "username", p.username);
        p.skin = str(m, "skin", p.skin);
        p.autoJava = bool(m, "autoJava", p.autoJava);
        p.javaPath = str(m, "javaPath", p.javaPath);
        p.width = num(m, "width", p.width);
        p.height = num(m, "height", p.height);
        p.resizable = bool(m, "resizable", p.resizable);
        p.memoryMb = num(m, "memoryMb", p.memoryMb);
        p.jvmArgs = str(m, "jvmArgs", p.jvmArgs);
        p.instance = str(m, "instance", p.instance);
        p.account = str(m, "account", p.account);
        return p;
    }

    public LauncherProfile copy(String newName) {
        LauncherProfile c = fromMap(toMap());
        c.id = UUID.randomUUID().toString();
        c.name = newName;
        return c;
    }

    private static String str(Map<String, Object> m, String k, String def) {
        Object o = m.get(k);
        return o instanceof String ? (String) o : def;
    }

    private static boolean bool(Map<String, Object> m, String k, boolean def) {
        Object o = m.get(k);
        return o instanceof Boolean ? (Boolean) o : def;
    }

    private static int num(Map<String, Object> m, String k, int def) {
        Object o = m.get(k);
        return o instanceof Number ? ((Number) o).intValue() : def;
    }

    @Override public String toString() { return name; }
}
