import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Gestione mod nella cartella mods/ (globale). Attiva = file in mods/,
 * disattivata = file in mods-disabled/ (reversibile, nessuna cancellazione).
 * Legge i metadati dentro ogni jar per id/nome/versione: fabric.mod.json,
 * quilt.mod.json, META-INF/(neoforge.)mods.toml e mcmod.info. Include
 * anche il pannello Swing (tabella con checkbox) come inner class.
 */
public final class ModManager {

    private static final String FABRIC_META = "fabric.mod.json";

    /** Cartella "radice" che contiene mods/ e mods-disabled/ (cambia in base al loader scelto). */
    private volatile String gameDir;
    private final String rootDir;
    private final LibraryManager.Logger logger;

    public ModManager(String gameDir, LibraryManager.Logger logger) {
        this.rootDir = gameDir;
        this.gameDir = gameDir;
        this.logger = logger;
    }

    public static final class ModEntry {
        public final String id;
        public final String name;
        public final String version;
        public final String description;
        public final File file;
        public final boolean enabled;
        /** Formato della mod: fabric, quilt, forge, neoforge, forge-legacy, optifine o "?" (sconosciuto). */
        public String loader = "?";

        ModEntry(String id, String name, String version, String description, File file, boolean enabled) {
            this.id = id;
            this.name = name;
            this.version = version;
            this.description = description;
            this.file = file;
            this.enabled = enabled;
        }
    }

    /** Punta il gestore a un'altra radice (es. l'istanza di un profilo Forge). */
    public void setBaseDir(File dir) { this.gameDir = dir.getPath(); }
    public File getBaseDir() { return new File(gameDir); }

    public File getModsDir() { return new File(gameDir, "mods"); }
    public File getDisabledDir() { return new File(gameDir, "mods-disabled"); }

    public List<ModEntry> listMods() {
        List<ModEntry> result = new ArrayList<>();
        scanDir(getModsDir(), true, result);
        scanDir(getDisabledDir(), false, result);
        result.sort(Comparator.comparing((ModEntry m) -> m.name.toLowerCase()));
        return result;
    }

    private void scanDir(File dir, boolean enabled, List<ModEntry> out) {
        File[] files = dir.listFiles((d, n) -> n.toLowerCase().endsWith(".jar"));
        if (files == null) return;
        for (File f : files) {
            try {
                out.add(readMetadata(f, enabled));
            } catch (Exception e) {
                logger.log("Mod illeggibile (" + f.getName() + "): " + e.getMessage());
                out.add(new ModEntry("?", f.getName(), "?", "", f, enabled));
            }
        }
    }

    private ModEntry readMetadata(File jar, boolean enabled) throws IOException {
        try (ZipFile zip = new ZipFile(jar)) {
            ModEntry e;
            if ((e = readFabric(zip, jar, enabled)) != null) return tag(e, "fabric");
            if ((e = readQuilt(zip, jar, enabled)) != null) return tag(e, "quilt");
            if ((e = readToml(zip, "META-INF/neoforge.mods.toml", jar, enabled)) != null) return tag(e, "neoforge");
            if ((e = readToml(zip, "META-INF/mods.toml", jar, enabled)) != null) {
                // OptiFine per Forge ha un mods.toml con id "optifine"
                return tag(e, "optifine".equalsIgnoreCase(e.id) ? "optifine" : "forge");
            }
            if ((e = readMcmodInfo(zip, jar, enabled)) != null) return tag(e, "forge-legacy");

            // OptiFine (e altre mod vecchie) non hanno metadati leggibili: riconoscimento dal nome.
            if (jar.getName().toLowerCase().startsWith("optifine")) {
                return tag(new ModEntry("optifine", "OptiFine", "", "", jar, enabled), "optifine");
            }
            return new ModEntry("?", jar.getName(), "?", "", jar, enabled);
        }
    }

    private static ModEntry tag(ModEntry e, String loader) {
        e.loader = loader;
        return e;
    }

    /**
     * Messaggi per le mod ATTIVE che il loader scelto non carichera': tipicamente una mod Fabric
     * dentro un'istanza Forge (o viceversa). Il gioco le ignora in silenzio, per questo e' utile dirlo.
     */
    public List<String> incompatibilities(ModLoaderKind kind) {
        java.util.Set<String> ok = new java.util.HashSet<>();
        switch (kind) {
            case FORGE:    ok.add("forge"); ok.add("forge-legacy"); ok.add("optifine"); break;
            case NEOFORGE: ok.add("neoforge"); break;
            case FABRIC:   ok.add("fabric"); break;
            case QUILT:    ok.add("quilt"); ok.add("fabric"); break;
            default:       return new ArrayList<>();
        }
        List<String> problems = new ArrayList<>();
        for (ModEntry m : listMods()) {
            if (!m.enabled || m.loader.equals("?") || ok.contains(m.loader)) continue;
            problems.add(m.file.getName() + " e' una mod \"" + m.loader + "\", non \"" + kind.name().toLowerCase()
                    + "\": questo loader la ignora.");
        }
        return problems;
    }

    private static String readText(ZipFile zip, ZipEntry entry) throws IOException {
        try (InputStream in = zip.getInputStream(entry);
             ByteArrayOutputStream buf = new ByteArrayOutputStream()) {
            byte[] data = new byte[8192];
            int n;
            while ((n = in.read(data)) != -1) buf.write(data, 0, n);
            return buf.toString("UTF-8");
        }
    }

    private ModEntry readFabric(ZipFile zip, File jar, boolean enabled) throws IOException {
        ZipEntry entry = zip.getEntry(FABRIC_META);
        if (entry == null) return null;
        Map<String, Object> meta = MinimalJson.parseObject(readText(zip, entry));
        String id = orEmpty(MinimalJson.asString(meta.get("id")));
        String name = orEmpty(MinimalJson.asString(meta.get("name")));
        if (name.isEmpty()) name = jar.getName();
        String version = orEmpty(MinimalJson.asString(meta.get("version")));
        String desc = orEmpty(MinimalJson.asString(meta.get("description")));
        return new ModEntry(id, name, version, desc, jar, enabled);
    }

    private ModEntry readQuilt(ZipFile zip, File jar, boolean enabled) throws IOException {
        ZipEntry entry = zip.getEntry("quilt.mod.json");
        if (entry == null) return null;
        Map<String, Object> loader = MinimalJson.asMap(MinimalJson.parseObject(readText(zip, entry)).get("quilt_loader"));
        Map<String, Object> md = MinimalJson.asMap(loader.get("metadata"));
        String name = orEmpty(MinimalJson.asString(md.get("name")));
        if (name.isEmpty()) name = jar.getName();
        return new ModEntry(orEmpty(MinimalJson.asString(loader.get("id"))), name,
                orEmpty(MinimalJson.asString(loader.get("version"))),
                orEmpty(MinimalJson.asString(md.get("description"))), jar, enabled);
    }

    /**
     * Forge (META-INF/mods.toml) e NeoForge (META-INF/neoforge.mods.toml). Non serve un parser TOML
     * completo: ci bastano i primi campi della prima tabella [[mods]].
     */
    private ModEntry readToml(ZipFile zip, String path, File jar, boolean enabled) throws IOException {
        ZipEntry entry = zip.getEntry(path);
        if (entry == null) return null;
        String text = readText(zip, entry);

        int mods = text.indexOf("[[mods]]");
        String section = mods >= 0 ? text.substring(mods + "[[mods]]".length()) : text;
        // ci fermiamo alla tabella successiva (es. [[dependencies.xxx]]) per non leggere campi altrui
        int next = section.indexOf("[[");
        if (next >= 0) section = section.substring(0, next);

        String id = tomlString(section, "modId");
        String name = tomlString(section, "displayName");
        String version = tomlString(section, "version");
        String desc = tomlString(section, "description");

        if (version.isEmpty() || version.contains("${")) {
            // version = "${file.jarVersion}": il valore vero sta nel MANIFEST del jar
            version = manifestVersion(zip);
        }
        if (name.isEmpty()) name = id.isEmpty() ? jar.getName() : id;
        return new ModEntry(id, name, version, desc, jar, enabled);
    }

    private static String tomlString(String section, String key) {
        java.util.regex.Matcher m = java.util.regex.Pattern
                .compile("(?m)^\\s*" + key + "\\s*=\\s*(?:\"([^\"]*)\"|\'([^\']*)\')")
                .matcher(section);
        if (!m.find()) return "";
        return m.group(1) != null ? m.group(1) : m.group(2);
    }

    private String manifestVersion(ZipFile zip) {
        try {
            ZipEntry mf = zip.getEntry("META-INF/MANIFEST.MF");
            if (mf == null) return "?";
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(?m)^Implementation-Version:\\s*(.+?)\\s*$").matcher(readText(zip, mf));
            return m.find() ? m.group(1) : "?";
        } catch (IOException e) {
            return "?";
        }
    }

    /** Forge legacy (<= 1.12.2): mcmod.info e' un array JSON (o {"modList":[...]}). */
    private ModEntry readMcmodInfo(ZipFile zip, File jar, boolean enabled) {
        try {
            ZipEntry entry = zip.getEntry("mcmod.info");
            if (entry == null) return null;
            Object root = MinimalJson.parseObject("{\"x\":" + readText(zip, entry) + "}").get("x");
            List<Object> list = root instanceof List ? MinimalJson.asList(root)
                    : MinimalJson.asList(MinimalJson.asMap(root).get("modList"));
            if (list.isEmpty()) return null;
            Map<String, Object> first = MinimalJson.asMap(list.get(0));
            String id = orEmpty(MinimalJson.asString(first.get("modid")));
            String name = orEmpty(MinimalJson.asString(first.get("name")));
            if (name.isEmpty()) name = id.isEmpty() ? jar.getName() : id;
            return new ModEntry(id, name, orEmpty(MinimalJson.asString(first.get("version"))),
                    orEmpty(MinimalJson.asString(first.get("description"))), jar, enabled);
        } catch (Exception e) {
            return null; // mcmod.info scritto male e' comune: si ricade sul nome del file
        }
    }

    private static String orEmpty(String s) { return s == null ? "" : s; }

    public void setEnabled(ModEntry mod, boolean enabled) throws IOException {
        if (mod.enabled == enabled) return;
        File targetDir = enabled ? getModsDir() : getDisabledDir();
        targetDir.mkdirs();
        File target = new File(targetDir, mod.file.getName());
        Files.move(mod.file.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
        logger.log((enabled ? "Attivata" : "Disattivata") + " mod: " + mod.name);
    }

    public ModEntry install(File sourceJar, boolean installEnabled) throws IOException {
        File targetDir = installEnabled ? getModsDir() : getDisabledDir();
        targetDir.mkdirs();
        File target = new File(targetDir, sourceJar.getName());
        int n = 1;
        while (target.exists()) {
            String base = sourceJar.getName().replaceFirst("(?i)\\.jar$", "");
            target = new File(targetDir, base + " (" + n++ + ").jar");
        }
        Files.copy(sourceJar.toPath(), target.toPath(), StandardCopyOption.COPY_ATTRIBUTES);
        logger.log("Installata mod: " + target.getName());
        return readMetadata(target, installEnabled);
    }

    public void delete(ModEntry mod) throws IOException {
        Files.deleteIfExists(mod.file.toPath());
        logger.log("Rimossa mod: " + mod.name);
    }

    // ================= PANNELLO UI =================

    /** Tabella con checkbox attiva/disattiva + pulsanti Aggiungi/Rimuovi/Aggiorna. */
    public static final class Panel extends JPanel {

        private final ModManager modManager;
        private final Function<String, String> t;
        private final LibraryManager.Logger logger;
        private final TableModel tableModel;
        private final JTable table;
        private final JLabel countLabel = new JLabel();
        private final JButton addButton = new JButton();
        private final JButton removeButton = new JButton();
        private final JButton refreshButton = new JButton();
        private final JButton openFolderButton = new JButton();
        private final JLabel pathLabel = new JLabel();
        private boolean dimmed;
        private String dimMessage = "";

        public Panel(ModManager modManager, Function<String, String> t, LibraryManager.Logger logger) {
            this.modManager = modManager;
            this.t = t;
            this.logger = logger;

            tableModel = new TableModel(this::onToggle);
            table = new JTable(tableModel);

            setLayout(new BorderLayout(0, 6));
            setBorder(new EmptyBorder(8, 12, 8, 12));

            table.setRowHeight(24);
            table.setFillsViewportHeight(true);
            // Altezza fissa del riquadro (4 righe + intestazione, poi si allarga con la finestra): se le mod sono di piu' compare lo scroll.
            table.setPreferredScrollableViewportSize(new Dimension(400, 4 * 24));
            table.getColumnModel().getColumn(0).setMaxWidth(40);

            add(new JScrollPane(table), BorderLayout.CENTER);
            pathLabel.setForeground(java.awt.Color.GRAY);
            JPanel north = new JPanel(new BorderLayout(8, 0));
            north.add(pathLabel, BorderLayout.CENTER);
            north.add(countLabel, BorderLayout.EAST);
            add(north, BorderLayout.NORTH);
            openFolderButton.addActionListener(e -> openFolder());

            addButton.addActionListener(e -> chooseAndInstall());
            removeButton.addActionListener(e -> removeSelected());
            refreshButton.addActionListener(e -> refresh());

            // 2x2: i quattro pulsanti stanno anche in una colonna stretta
            JPanel buttons = new JPanel(new GridLayout(2, 2, 6, 6));
            buttons.add(addButton);
            buttons.add(removeButton);
            buttons.add(refreshButton);
            buttons.add(openFolderButton);
            add(buttons, BorderLayout.SOUTH);

            applyLanguage();
            refresh();
        }

        /** Rilegge testi e intestazioni dal dizionario (da richiamare al cambio lingua). */
        public void applyLanguage() {
            addButton.setText(t.apply("modAdd"));
            removeButton.setText(t.apply("modRemove"));
            refreshButton.setText(t.apply("modRefresh"));
            openFolderButton.setText(t.apply("modOpenFolder"));

            String[] names = {"ON", t.apply("modColName"), t.apply("modColVersion"), "ID"};
            for (int i = 0; i < names.length; i++) {
                table.getColumnModel().getColumn(i).setHeaderValue(names[i]);
            }
            table.getTableHeader().repaint();
            updateCount();
        }

        /**
         * Chiamato dalla tabella quando l'utente spunta/deseleziona una checkbox.
         * (Prima il valore nuovo veniva scartato da TableModel.setValueAt, per questo
         * le checkbox sembravano non fare nulla.)
         */
        private void onToggle(ModEntry mod, boolean want) {
            table.setEnabled(false); // evita doppi click mentre il file viene spostato
            new Thread(() -> {
                try {
                    modManager.setEnabled(mod, want);
                    SwingUtilities.invokeLater(this::refresh);
                } catch (IOException ex) {
                    SwingUtilities.invokeLater(() -> {
                        JOptionPane.showMessageDialog(this, ex.getMessage());
                        refresh();
                    });
                }
            }, "mod-toggle").start();
        }

        public void refresh() {
            tableModel.setMods(modManager.listMods());
            table.setEnabled(!dimmed);
            String full = modManager.getModsDir().getPath();
            pathLabel.setText(t.apply("modFolder") + shortPath(full));
            pathLabel.setToolTipText(full);
            updateCount();
        }

        /** Percorso relativo alla cartella del launcher (quello intero resta nel tooltip). */
        private String shortPath(String full) {
            String root = modManager.rootDir;
            if (full.startsWith(root)) {
                String rel = full.substring(root.length());
                if (rel.startsWith(File.separator)) rel = rel.substring(1);
                return rel.isEmpty() ? full : rel;
            }
            return full;
        }

        /**
         * Oscura il pannello (per le versioni vanilla, dove le mod non servono) mostrando un
         * messaggio al centro; i controlli vengono disabilitati.
         */
        public void setDimmed(boolean dim, String message) {
            dimmed = dim;
            dimMessage = message == null ? "" : message;
            table.setEnabled(!dim);
            addButton.setEnabled(!dim);
            removeButton.setEnabled(!dim);
            refreshButton.setEnabled(!dim);
            openFolderButton.setEnabled(!dim);
            repaint();
        }

        /**
         * Con il pannello oscurato diciamo a Swing che i figli "si sovrappongono" (lo strato scuro sta
         * sopra la tabella). Cosi' ogni ridisegno di un figlio, per esempio la tabella dopo refresh(),
         * riparte da qui e ripassa dallo strato scuro, invece di ridisegnare la tabella da sola
         * (opaca) e cancellare l'oscuramento su quella zona.
         */
        @Override
        public boolean isOptimizedDrawingEnabled() {
            return !dimmed;
        }

        @Override
        protected void paintChildren(Graphics g0) {
            super.paintChildren(g0);
            if (!dimmed) return;
            Graphics2D g = (Graphics2D) g0.create();
            try {
                g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
                g.setColor(new java.awt.Color(40, 44, 52, 150));
                g.fillRect(0, 0, getWidth(), getHeight());
                g.setColor(java.awt.Color.WHITE);
                g.setFont(getFont().deriveFont(Font.BOLD, 13f));
                FontMetrics fm = g.getFontMetrics();
                String[] lines = dimMessage.split("\n");
                int y = (getHeight() - lines.length * fm.getHeight()) / 2 + fm.getAscent();
                for (String line : lines) {
                    g.drawString(line, (getWidth() - fm.stringWidth(line)) / 2, y);
                    y += fm.getHeight();
                }
            } finally {
                g.dispose();
            }
        }

        private void openFolder() {
            File dir = modManager.getModsDir();
            dir.mkdirs();
            try {
                java.awt.Desktop.getDesktop().open(dir);
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(this, dir.getPath());
            }
        }

        private void updateCount() {
            List<ModEntry> mods = tableModel.getMods();
            int enabled = 0;
            for (ModEntry m : mods) if (m.enabled) enabled++;
            countLabel.setText(t.apply("modCount")
                    .replace("{enabled}", String.valueOf(enabled))
                    .replace("{total}", String.valueOf(mods.size())));
        }

        private void chooseAndInstall() {
            JFileChooser chooser = new JFileChooser();
            chooser.setMultiSelectionEnabled(true);
            chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("Mod (.jar)", "jar"));
            if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
            File[] files = chooser.getSelectedFiles();
            new Thread(() -> {
                for (File f : files) {
                    try {
                        modManager.install(f, true);
                    } catch (IOException ex) {
                        logger.log("Errore installando " + f.getName() + ": " + ex.getMessage());
                    }
                }
                SwingUtilities.invokeLater(this::refresh);
            }, "mod-install").start();
        }

        private void removeSelected() {
            int[] rows = table.getSelectedRows();
            if (rows.length == 0) return;
            int confirm = JOptionPane.showConfirmDialog(this,
                    t.apply("modRemoveConfirm"), t.apply("modRemove"),
                    JOptionPane.YES_NO_OPTION);
            if (confirm != JOptionPane.YES_OPTION) return;
            List<ModEntry> toRemove = new ArrayList<>();
            for (int r : rows) toRemove.add(tableModel.get(r));
            new Thread(() -> {
                for (ModEntry m : toRemove) {
                    try { modManager.delete(m); }
                    catch (IOException ex) { logger.log("Errore rimuovendo " + m.name + ": " + ex.getMessage()); }
                }
                SwingUtilities.invokeLater(this::refresh);
            }, "mod-remove").start();
        }

        private static final class TableModel extends AbstractTableModel {
            private List<ModEntry> mods = new ArrayList<>();
            private boolean[] shown = new boolean[0];
            private final BiConsumer<ModEntry, Boolean> onToggle;
            private final String[] cols = {"ON", "Nome", "Versione", "ID"};

            TableModel(BiConsumer<ModEntry, Boolean> onToggle) {
                this.onToggle = onToggle;
            }

            void setMods(List<ModEntry> mods) {
                this.mods = mods;
                this.shown = new boolean[mods.size()];
                for (int i = 0; i < shown.length; i++) shown[i] = mods.get(i).enabled;
                fireTableDataChanged();
            }

            List<ModEntry> getMods() { return mods; }

            ModEntry get(int row) { return mods.get(row); }

            @Override public int getRowCount() { return mods.size(); }
            @Override public int getColumnCount() { return cols.length; }
            @Override public String getColumnName(int c) { return cols[c]; }
            @Override public Class<?> getColumnClass(int c) { return c == 0 ? Boolean.class : String.class; }
            @Override public boolean isCellEditable(int r, int c) { return c == 0; }

            @Override
            public Object getValueAt(int r, int c) {
                ModEntry m = mods.get(r);
                switch (c) {
                    case 0: return shown[r];
                    case 1: return m.name;
                    case 2: return m.version;
                    case 3: return m.id;
                    default: return "";
                }
            }

            @Override
            public void setValueAt(Object v, int r, int c) {
                if (c != 0 || r < 0 || r >= mods.size()) return;
                boolean want = Boolean.TRUE.equals(v);
                ModEntry mod = mods.get(r);
                if (want == mod.enabled) return;
                shown[r] = want;               // aggiornamento ottimistico: la spunta resta subito
                fireTableCellUpdated(r, c);
                if (onToggle != null) onToggle.accept(mod, want);
            }
        }
    }
}