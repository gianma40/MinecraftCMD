import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

/**
 * Gestione di resource pack e shader della cartella di gioco in uso: aggiungere, rimuovere, aprire la
 * cartella, cercare su Modrinth e (per i resource pack) attivare/disattivare in options.txt.
 * Le cartelle resourcepacks/ e shaderpacks/ sono condivise tra tutte le istanze.
 */
public final class ContentDialog extends JDialog {

    private final Function<String, String> t;

    public ContentDialog(JFrame owner, File baseDir, boolean newStyleIds, ModLoaderKind kind, String gameVersion,
                         Function<String, String> t, Runnable onChanged) {
        super(owner, t.apply("ctTitle"), true);
        this.t = t;
        setSize(720, 460);
        setLocationRelativeTo(owner);
        setLayout(new BorderLayout());

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab(t.apply("mrType_resourcepack"),
                new PackPanel(owner, new File(baseDir, "resourcepacks"), new File(baseDir, "options.txt"),
                        true, newStyleIds, "resourcepack", kind, gameVersion, baseDir, onChanged));
        tabs.addTab(t.apply("mrType_shader"),
                new PackPanel(owner, new File(baseDir, "shaderpacks"), null,
                        false, newStyleIds, "shader", kind, gameVersion, baseDir, onChanged));
        add(tabs, BorderLayout.CENTER);
        setVisible(true);
    }

    private final class PackPanel extends JPanel {
        private final File dir;
        private final File options;
        private final boolean supportsActive;
        private final boolean newStyle;
        private final List<File> files = new ArrayList<>();
        private final List<String> activeIds = new ArrayList<>();
        private final JTable table;
        private final AbstractTableModel model;

        PackPanel(JFrame owner, File dir, File options, boolean supportsActive, boolean newStyle, String modrinthType,
                  ModLoaderKind kind, String gameVersion, File baseDir, Runnable onChanged) {
            this.dir = dir;
            this.options = options;
            this.supportsActive = supportsActive;
            this.newStyle = newStyle;
            setLayout(new BorderLayout(0, 8));
            setBorder(new EmptyBorder(10, 10, 10, 10));

            model = new AbstractTableModel() {
                @Override public int getRowCount() { return files.size(); }
                @Override public int getColumnCount() { return PackPanel.this.supportsActive ? 3 : 2; }
                @Override public String getColumnName(int c) {
                    int col = PackPanel.this.supportsActive ? c : c + 1;
                    return col == 0 ? "ON" : col == 1 ? t.apply("modColName") : t.apply("ctSize");
                }
                @Override public Object getValueAt(int r, int c) {
                    int col = PackPanel.this.supportsActive ? c : c + 1;
                    File f = files.get(r);
                    if (col == 0) return isActive(f);
                    if (col == 1) return f.getName();
                    return SafeFiles.human(SafeFiles.size(f.toPath()));
                }
                @Override public Class<?> getColumnClass(int c) {
                    return PackPanel.this.supportsActive && c == 0 ? Boolean.class : String.class;
                }
                @Override public boolean isCellEditable(int r, int c) { return PackPanel.this.supportsActive && c == 0; }
                @Override public void setValueAt(Object v, int r, int c) {
                    if (PackPanel.this.supportsActive && c == 0) toggle(files.get(r), (Boolean) v);
                }
            };
            table = new JTable(model);
            if (supportsActive) table.getColumnModel().getColumn(0).setMaxWidth(40);
            add(new JScrollPane(table), BorderLayout.CENTER);

            JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEFT, 6, 0));
            JButton add = new JButton(t.apply("modAdd"));
            JButton remove = new JButton(t.apply("modRemove"));
            JButton open = new JButton(t.apply("modOpenFolder"));
            JButton modrinth = new JButton(t.apply("ctSearchModrinth"));
            buttons.add(add);
            buttons.add(remove);
            buttons.add(open);
            buttons.add(modrinth);
            JPanel south = new JPanel(new BorderLayout(0, 4));
            south.add(buttons, BorderLayout.NORTH);
            JLabel note = new JLabel(t.apply(supportsActive ? "ctNoteResource" : "ctNoteShader"));
            note.setForeground(Color.GRAY);
            south.add(note, BorderLayout.SOUTH);
            add(south, BorderLayout.SOUTH);

            add.addActionListener(e -> addFiles());
            remove.addActionListener(e -> removeSelected());
            open.addActionListener(e -> {
                dir.mkdirs();
                try { Desktop.getDesktop().open(dir); } catch (Exception ex) { JOptionPane.showMessageDialog(this, dir.getPath()); }
            });
            modrinth.addActionListener(e -> {
                new ModrinthDialog(owner, kind, gameVersion, baseDir, t, () -> { reload(); if (onChanged != null) onChanged.run(); }, modrinthType);
                reload();
            });
            reload();
        }

        private boolean isActive(File f) {
            return activeIds.contains("file/" + f.getName()) || activeIds.contains(f.getName());
        }

        private void reload() {
            files.clear();
            File[] list = dir.listFiles();
            if (list != null) {
                Arrays.sort(list, Comparator.comparing(f -> f.getName().toLowerCase()));
                for (File f : list) {
                    // il pack della skin e' gestito dal launcher: qui non si mostra
                    if (f.getName().equals(SkinManager.PACK_FILE)) continue;
                    if (f.getName().endsWith(".part") || f.getName().startsWith(".")) continue;
                    files.add(f);
                }
            }
            activeIds.clear();
            if (supportsActive && options != null) activeIds.addAll(OptionsFile.getList(options, "resourcePacks"));
            model.fireTableDataChanged();
        }

        private void toggle(File f, boolean on) {
            try {
                List<String> ids = new ArrayList<>(OptionsFile.getList(options, "resourcePacks"));
                String id = newStyle ? "file/" + f.getName() : f.getName();
                ids.remove("file/" + f.getName());
                ids.remove(f.getName());
                if (on) {
                    if (ids.isEmpty() && newStyle) ids.add("vanilla");
                    // in cima alla pila ma sotto al pack della skin, se c'e'
                    String skinId = newStyle ? "file/" + SkinManager.PACK_FILE : SkinManager.PACK_FILE;
                    int skinAt = ids.indexOf(skinId);
                    ids.add(skinAt >= 0 ? skinAt : ids.size(), id);
                }
                OptionsFile.setList(options, "resourcePacks", ids);
            } catch (IOException ex) {
                JOptionPane.showMessageDialog(this, ex.getMessage());
            }
            reload();
        }

        private void addFiles() {
            JFileChooser chooser = new JFileChooser();
            chooser.setMultiSelectionEnabled(true);
            if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
            dir.mkdirs();
            for (File f : chooser.getSelectedFiles()) {
                try {
                    if (f.isFile()) Files.copy(f.toPath(), new File(dir, f.getName()).toPath(), StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException ex) {
                    JOptionPane.showMessageDialog(this, ex.getMessage());
                }
            }
            reload();
        }

        private void removeSelected() {
            int row = table.getSelectedRow();
            if (row < 0) return;
            File f = files.get(row);
            if (JOptionPane.showConfirmDialog(this, String.format(t.apply("ctConfirmRemove"), f.getName()),
                    t.apply("ctTitle"), JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
            try {
                if (supportsActive && isActive(f)) toggle(f, false);
                SafeFiles.deleteRecursive(f.toPath());
            } catch (IOException ex) {
                JOptionPane.showMessageDialog(this, ex.getMessage());
            }
            reload();
        }
    }
}
