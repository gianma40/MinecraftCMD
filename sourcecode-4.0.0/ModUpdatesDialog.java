import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.table.AbstractTableModel;
import java.awt.*;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/** Controlla gli aggiornamenti delle mod installate (Modrinth, per hash) e aggiorna quelle scelte. */
public final class ModUpdatesDialog extends JDialog {

    private final Function<String, String> t;
    private final File baseDir;
    private final Runnable onChanged;
    private final List<String> loaders;
    private final String gameVersion;
    private final List<ModUpdater.Update> updates = new ArrayList<>();
    private final List<Boolean> selected = new ArrayList<>();
    private final JLabel status = new JLabel(" ");
    private final JButton updateButton;
    private final AbstractTableModel model = new AbstractTableModel() {
        @Override public int getRowCount() { return updates.size(); }
        @Override public int getColumnCount() { return 3; }
        @Override public String getColumnName(int c) {
            return c == 0 ? "" : c == 1 ? t.apply("modColName") : t.apply("muNew");
        }
        @Override public Class<?> getColumnClass(int c) { return c == 0 ? Boolean.class : String.class; }
        @Override public boolean isCellEditable(int r, int c) { return c == 0; }
        @Override public Object getValueAt(int r, int c) {
            ModUpdater.Update u = updates.get(r);
            if (c == 0) return selected.get(r);
            if (c == 1) return u.file.getName();
            return u.latest.primaryFile().filename + "  (" + u.latest.versionNumber + ")";
        }
        @Override public void setValueAt(Object v, int r, int c) {
            if (c == 0) selected.set(r, (Boolean) v);
        }
    };

    public ModUpdatesDialog(JFrame owner, ModLoaderKind kind, String gameVersion, File baseDir,
                            Function<String, String> t, Runnable onChanged) {
        super(owner, t.apply("muTitle"), true);
        this.t = t;
        this.baseDir = baseDir;
        this.onChanged = onChanged;
        this.loaders = ModrinthDialog.loadersFor(kind);
        this.gameVersion = gameVersion;
        setSize(720, 420);
        setLocationRelativeTo(owner);
        setLayout(new BorderLayout(0, 8));

        JTable table = new JTable(model);
        table.getColumnModel().getColumn(0).setMaxWidth(32);
        table.getColumnModel().getColumn(1).setPreferredWidth(240);
        JScrollPane sp = new JScrollPane(table);
        sp.setBorder(new EmptyBorder(10, 10, 0, 10));
        add(sp, BorderLayout.CENTER);

        updateButton = new JButton(t.apply("muUpdate"));
        updateButton.setEnabled(false);
        JButton close = new JButton(t.apply("vdClose"));
        close.addActionListener(e -> dispose());
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(updateButton);
        buttons.add(close);
        JPanel south = new JPanel(new BorderLayout(0, 6));
        south.setBorder(new EmptyBorder(0, 12, 10, 12));
        south.add(status, BorderLayout.CENTER);
        south.add(buttons, BorderLayout.SOUTH);
        add(south, BorderLayout.SOUTH);

        updateButton.addActionListener(e -> applySelected());

        if (loaders == null) {
            status.setText(t.apply("mrNeedLoader"));
        } else {
            status.setText(t.apply("muChecking"));
            new Thread(this::check, "mod-updates-check").start();
        }
        setVisible(true);
    }

    private void check() {
        try {
            List<ModUpdater.Update> found = new ModUpdater(new ModrinthClient())
                    .check(new File(baseDir, "mods"), loaders, gameVersion);
            SwingUtilities.invokeLater(() -> {
                updates.clear();
                selected.clear();
                updates.addAll(found);
                for (int i = 0; i < found.size(); i++) selected.add(Boolean.TRUE);
                model.fireTableDataChanged();
                updateButton.setEnabled(!found.isEmpty());
                status.setText(found.isEmpty() ? t.apply("muNone") : String.format(t.apply("muFound"), found.size()));
            });
        } catch (Exception ex) {
            SwingUtilities.invokeLater(() -> status.setText(t.apply("mrError") + ex.getMessage()));
        }
    }

    private void applySelected() {
        final List<ModUpdater.Update> todo = new ArrayList<>();
        for (int i = 0; i < updates.size(); i++) if (selected.get(i)) todo.add(updates.get(i));
        if (todo.isEmpty()) return;
        updateButton.setEnabled(false);
        status.setText(t.apply("muUpdating"));
        new Thread(() -> {
            int ok = 0;
            String error = null;
            for (ModUpdater.Update u : todo) {
                try {
                    new ModUpdater(new ModrinthClient()).apply(u, new File(baseDir, "mods-backup"), null);
                    ok++;
                } catch (Exception ex) {
                    error = u.file.getName() + ": " + ex.getMessage();
                }
            }
            final int done = ok;
            final String err = error;
            SwingUtilities.invokeLater(() -> {
                status.setText(String.format(t.apply("muDone"), done) + (err == null ? "" : "  " + err));
                if (onChanged != null) onChanged.run();
                new Thread(this::check, "mod-updates-recheck").start();
            });
        }, "mod-updates-apply").start();
    }
}
