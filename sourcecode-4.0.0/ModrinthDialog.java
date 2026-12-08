import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Function;

/** Cerca e installa mod, resource pack e shader da Modrinth per la versione/loader selezionati. */
public final class ModrinthDialog extends JDialog {

    private static final String[] TYPES = {"mod", "resourcepack", "shader"};

    private final ModLoaderKind kind;
    private final String gameVersion;
    private final File baseDir;
    private final Function<String, String> t;
    private final Runnable onChanged;
    private final ModrinthClient client = new ModrinthClient();

    private final JComboBox<String> typeBox = new JComboBox<>();
    private final JTextField queryField = new JTextField();
    private final DefaultListModel<ModrinthClient.Hit> model = new DefaultListModel<>();
    private final JList<ModrinthClient.Hit> list = new JList<>(model);
    private final JTextArea details = new JTextArea(4, 20);
    private final JLabel status = new JLabel(" ");
    private final JButton installButton;
    private final JButton searchButton;
    private int searchId = 0;

    public ModrinthDialog(JFrame owner, ModLoaderKind kind, String gameVersion, File baseDir,
                          Function<String, String> t, Runnable onChanged) {
        this(owner, kind, gameVersion, baseDir, t, onChanged, null);
    }

    /** initialType: "mod", "resourcepack", "shader" oppure null (mod se possibile, altrimenti resource pack). */
    public ModrinthDialog(JFrame owner, ModLoaderKind kind, String gameVersion, File baseDir,
                          Function<String, String> t, Runnable onChanged, String initialType) {
        super(owner, t.apply("mrTitle"), true);
        this.kind = kind;
        this.gameVersion = gameVersion;
        this.baseDir = baseDir;
        this.t = t;
        this.onChanged = onChanged;
        setSize(760, 560);
        setLocationRelativeTo(owner);
        setLayout(new BorderLayout(0, 8));

        for (String type : TYPES) typeBox.addItem(t.apply("mrType_" + type));
        searchButton = new JButton(t.apply("mrSearch"));
        installButton = new JButton(t.apply("mrInstall"));
        installButton.setEnabled(false);

        JPanel top = new JPanel(new BorderLayout(6, 0));
        top.setBorder(new EmptyBorder(10, 10, 0, 10));
        top.add(typeBox, BorderLayout.WEST);
        top.add(queryField, BorderLayout.CENTER);
        top.add(searchButton, BorderLayout.EAST);
        JLabel target = new JLabel(t.apply("mrFor") + gameVersion + (loadersFor(kind) == null ? "" : " / " + loadersFor(kind)));
        target.setForeground(Color.GRAY);
        JPanel north = new JPanel(new BorderLayout(0, 4));
        north.add(top, BorderLayout.NORTH);
        JPanel tp = new JPanel(new BorderLayout());
        tp.setBorder(new EmptyBorder(0, 12, 0, 12));
        tp.add(target, BorderLayout.CENTER);
        north.add(tp, BorderLayout.SOUTH);
        add(north, BorderLayout.NORTH);

        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object value, int index, boolean sel, boolean focus) {
                JLabel c = (JLabel) super.getListCellRendererComponent(l, value, index, sel, focus);
                ModrinthClient.Hit h = (ModrinthClient.Hit) value;
                c.setText("<html><b>" + esc(h.title) + "</b> &nbsp; <font color='gray'>" + esc(h.author)
                        + " · " + humanCount(h.downloads) + "</font></html>");
                return c;
            }
        });
        list.addListSelectionListener(e -> {
            ModrinthClient.Hit h = list.getSelectedValue();
            details.setText(h == null ? "" : h.description);
            details.setCaretPosition(0);
            installButton.setEnabled(h != null);
        });
        JScrollPane sp = new JScrollPane(list);
        sp.setBorder(new EmptyBorder(0, 10, 0, 10));
        add(sp, BorderLayout.CENTER);

        details.setEditable(false);
        details.setLineWrap(true);
        details.setWrapStyleWord(true);
        details.setBackground(getBackground());
        JPanel south = new JPanel(new BorderLayout(0, 6));
        south.setBorder(new EmptyBorder(0, 12, 10, 12));
        south.add(new JScrollPane(details), BorderLayout.NORTH);
        south.add(status, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(installButton);
        JButton close = new JButton(t.apply("vdClose"));
        close.addActionListener(e -> dispose());
        buttons.add(close);
        south.add(buttons, BorderLayout.SOUTH);
        add(south, BorderLayout.SOUTH);

        searchButton.addActionListener(e -> search());
        queryField.addActionListener(e -> search());
        typeBox.addActionListener(e -> search());
        installButton.addActionListener(e -> install());

        // con una versione vanilla le mod non servono: si parte dai resource pack
        if (initialType != null) typeBox.setSelectedIndex(Math.max(0, Arrays.asList(TYPES).indexOf(initialType)));
        else if (loadersFor(kind) == null) typeBox.setSelectedIndex(1);
        search();
        setVisible(true);
    }

    /** Loader Modrinth compatibili con la versione scelta (null = vanilla, nessuna mod). */
    static List<String> loadersFor(ModLoaderKind kind) {
        switch (kind) {
            case FABRIC:   return Arrays.asList("fabric");
            case QUILT:    return Arrays.asList("quilt", "fabric");
            case FORGE:    return Arrays.asList("forge");
            case NEOFORGE: return Arrays.asList("neoforge");
            default:       return null;
        }
    }

    private String selectedType() {
        return TYPES[Math.max(0, typeBox.getSelectedIndex())];
    }

    private void search() {
        final String type = selectedType();
        if (type.equals("mod") && loadersFor(kind) == null) {
            model.clear();
            status.setText(t.apply("mrNeedLoader"));
            return;
        }
        final int id = ++searchId;
        status.setText(t.apply("mrSearching"));
        final String q = queryField.getText().trim();
        new Thread(() -> {
            try {
                List<ModrinthClient.Hit> hits = client.search(q, type, loadersFor(kind), gameVersion, 30);
                SwingUtilities.invokeLater(() -> {
                    if (id != searchId) return;
                    model.clear();
                    for (ModrinthClient.Hit h : hits) model.addElement(h);
                    status.setText(hits.isEmpty() ? t.apply("mrNoResults") : " ");
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    if (id == searchId) status.setText(t.apply("mrError") + ex.getMessage());
                });
            }
        }, "modrinth-search").start();
    }

    private void install() {
        final ModrinthClient.Hit hit = list.getSelectedValue();
        if (hit == null) return;
        final String type = selectedType();
        final File dir = new File(baseDir, type.equals("mod") ? "mods" : type.equals("resourcepack") ? "resourcepacks" : "shaderpacks");
        installButton.setEnabled(false);
        status.setText(t.apply("mrInstalling") + hit.title + " ...");

        new Thread(() -> {
            try {
                List<String> done = new ModrinthInstaller(client, dir, loadersFor(kind), gameVersion,
                        type.equals("mod"), msg -> { }).install(hit.projectId, null);
                SwingUtilities.invokeLater(() -> {
                    status.setText(done.isEmpty() ? t.apply("mrAlreadyThere") : t.apply("mrInstalled") + String.join(", ", done));
                    installButton.setEnabled(true);
                    if (onChanged != null) onChanged.run();
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    status.setText(t.apply("mrError") + ex.getMessage());
                    installButton.setEnabled(true);
                });
            }
        }, "modrinth-install").start();
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String humanCount(long n) {
        if (n >= 1_000_000) return String.format(java.util.Locale.ROOT, "%.1fM", n / 1_000_000.0);
        if (n >= 1_000) return String.format(java.util.Locale.ROOT, "%.1fk", n / 1_000.0);
        return String.valueOf(n);
    }
}
