import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Elenco dei profili salvato in profiles.json (scrittura atomica). */
public final class ProfileStore {
    private final File file;
    private final List<LauncherProfile> profiles = new ArrayList<>();
    private String selectedId;

    public ProfileStore(File file) {
        this.file = file;
        load();
    }

    public boolean isEmpty() { return profiles.isEmpty(); }

    public List<LauncherProfile> list() { return new ArrayList<>(profiles); }

    public LauncherProfile selected() {
        for (LauncherProfile p : profiles) if (p.id.equals(selectedId)) return p;
        return profiles.isEmpty() ? null : profiles.get(0);
    }

    public void select(LauncherProfile p) { selectedId = p.id; }

    public void add(LauncherProfile p) {
        profiles.add(p);
        if (selectedId == null) selectedId = p.id;
    }

    /** Rimuove il profilo; non si puo' togliere l'ultimo. */
    public boolean remove(LauncherProfile p) {
        if (profiles.size() <= 1) return false;
        profiles.remove(p);
        if (p.id.equals(selectedId)) selectedId = profiles.get(0).id;
        return true;
    }

    public LauncherProfile findByName(String name) {
        for (LauncherProfile p : profiles) if (p.name.equalsIgnoreCase(name)) return p;
        return null;
    }

    /** Nome libero: "Nome", "Nome (2)", ... */
    public String uniqueName(String base) {
        String n = base;
        int i = 2;
        while (findByName(n) != null) n = base + " (" + i++ + ")";
        return n;
    }

    private void load() {
        if (!file.isFile()) return;
        try {
            String text = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
            Map<String, Object> root = MinimalJson.parseObject(text);
            selectedId = MinimalJson.asString(root.get("selected"));
            for (Object o : MinimalJson.asList(root.get("profiles"))) {
                profiles.add(LauncherProfile.fromMap(MinimalJson.asMap(o)));
            }
        } catch (Exception e) {
            profiles.clear(); // file illeggibile: si riparte (verra' creato un profilo dalle preferenze)
        }
    }

    public void save() {
        try {
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("selected", selectedId);
            List<Object> list = new ArrayList<>();
            for (LauncherProfile p : profiles) list.add(p.toMap());
            root.put("profiles", list);
            File tmp = new File(file.getAbsolutePath() + ".tmp");
            Files.write(tmp.toPath(), JsonOut.stringify(root).getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ignored) {
            // non bloccante: al prossimo salvataggio si riprova
        }
    }
}
