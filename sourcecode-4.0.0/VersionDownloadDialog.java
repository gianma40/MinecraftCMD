import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.TreePath;
import javax.swing.tree.TreeSelectionModel;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FlowLayout;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Finestra "Scarica versioni": mostra tutte le versioni dei manifest Mojang
 * raggruppate per categoria (Pre-classic, Classic, Indev, Infdev, Alpha,
 * Beta, Release, Snapshot, Altro) in un albero espandibile, con filtro di
 * ricerca e selezione multipla. Le versioni gia' scaricate hanno una spunta.
 *
 * Il download vero e proprio e' in VersionDownloader; qui c'e' solo la UI.
 * Quando finisce un download viene chiamato onChanged (sull'EDT) cosi' la
 * finestra principale puo' ricaricare la lista delle versioni installate.
 */
public final class VersionDownloadDialog extends JDialog {

    private final String gameDir;
    private final Function<String, String> t;
    private final boolean english;
    private final Runnable onChanged;
    private final LibraryManager.Logger logger;

    private final JTree tree = new JTree(new DefaultTreeModel(new DefaultMutableTreeNode()));
    private final JTextField filterField = new JTextField();
    private final JLabel statusLabel = new JLabel(" ");
    private final JProgressBar bar = new JProgressBar(0, 100);
    private final JButton downloadButton = new JButton();
    private final JButton closeButton = new JButton();

    private Map<VersionCatalog.Category, List<VersionCatalog.Entry>> data;
    private boolean busy = false;

    private static final class CategoryItem {
        final String label;
        final int count;

        CategoryItem(String label, int count) {
            this.label = label;
            this.count = count;
        }
    }

    public VersionDownloadDialog(JFrame owner, String gameDir, Function<String, String> t, boolean english,
                                 LibraryManager.Logger logger, Runnable onChanged) {
        super(owner, t.apply("vdTitle"), true);
        this.gameDir = gameDir;
        this.t = t;
        this.english = english;
        this.logger = logger;
        this.onChanged = onChanged;

        setSize(520, 620);
        setMinimumSize(new Dimension(420, 420));
        setLocationRelativeTo(owner);
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setLayout(new BorderLayout(0, 8));

        // ---------- filtro ----------
        JPanel top = new JPanel(new BorderLayout(8, 0));
        top.setBorder(new EmptyBorder(10, 12, 0, 12));
        top.add(new JLabel(t.apply("vdFilter")), BorderLayout.WEST);
        top.add(filterField, BorderLayout.CENTER);
        add(top, BorderLayout.NORTH);

        filterField.getDocument().addDocumentListener(new DocumentListener() {
            @Override public void insertUpdate(DocumentEvent e) { rebuildTree(); }
            @Override public void removeUpdate(DocumentEvent e) { rebuildTree(); }
            @Override public void changedUpdate(DocumentEvent e) { rebuildTree(); }
        });

        // ---------- albero ----------
        tree.setRootVisible(false);
        tree.setShowsRootHandles(true);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.DISCONTIGUOUS_TREE_SELECTION);
        tree.setCellRenderer(new Renderer());
        tree.setRowHeight(22);
        tree.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && !busy) {
                    TreePath p = tree.getPathForLocation(e.getX(), e.getY());
                    if (p != null && entryOf(p) != null) startDownload();
                }
            }
        });
        JScrollPane scroll = new JScrollPane(tree);
        scroll.setBorder(BorderFactory.createCompoundBorder(
                new EmptyBorder(0, 12, 0, 12),
                BorderFactory.createLineBorder(new java.awt.Color(0, 0, 0, 50))));
        add(scroll, BorderLayout.CENTER);

        // ---------- barra + pulsanti ----------
        bar.setStringPainted(true);
        bar.setString("");
        statusLabel.setFont(statusLabel.getFont().deriveFont(Font.PLAIN, 11f));

        downloadButton.setText(t.apply("vdDownload"));
        downloadButton.setEnabled(false);
        downloadButton.addActionListener(e -> startDownload());
        closeButton.setText(t.apply("vdClose"));
        closeButton.addActionListener(e -> dispose());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.add(downloadButton);
        buttons.add(closeButton);

        JPanel south = new JPanel(new BorderLayout(0, 6));
        south.setBorder(new EmptyBorder(0, 12, 12, 12));
        south.add(statusLabel, BorderLayout.NORTH);
        south.add(bar, BorderLayout.CENTER);
        south.add(buttons, BorderLayout.SOUTH);
        add(south, BorderLayout.SOUTH);

        tree.addTreeSelectionListener(e -> updateButton());

        statusLabel.setText(t.apply("vdLoading"));
        bar.setIndeterminate(true);
        loadCatalog();
    }

    // ================= caricamento manifest =================

    private void loadCatalog() {
        new Thread(() -> {
            try {
                Map<VersionCatalog.Category, List<VersionCatalog.Entry>> loaded =
                        new VersionCatalog(gameDir).load(logger);
                SwingUtilities.invokeLater(() -> {
                    data = loaded;
                    bar.setIndeterminate(false);
                    bar.setValue(0);
                    int total = 0;
                    for (List<VersionCatalog.Entry> l : loaded.values()) total += l.size();
                    statusLabel.setText(String.format(t.apply("vdLoaded"), total));
                    rebuildTree();
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    bar.setIndeterminate(false);
                    statusLabel.setText(t.apply("vdLoadError") + ex.getMessage());
                });
            }
        }, "version-manifest-loader").start();
    }

    // ================= albero =================

    private void rebuildTree() {
        if (data == null) return;
        String filter = filterField.getText().trim().toLowerCase();

        DefaultMutableTreeNode root = new DefaultMutableTreeNode();
        for (VersionCatalog.Category cat : VersionCatalog.Category.values()) {
            List<VersionCatalog.Entry> entries = data.get(cat);
            DefaultMutableTreeNode catNode = new DefaultMutableTreeNode();
            int count = 0;
            for (VersionCatalog.Entry e : entries) {
                if (!filter.isEmpty() && !e.id.toLowerCase().contains(filter)) continue;
                catNode.add(new DefaultMutableTreeNode(e));
                count++;
            }
            if (count == 0) continue;
            catNode.setUserObject(new CategoryItem(english ? cat.labelEn : cat.labelIt, count));
            root.add(catNode);
        }

        ((DefaultTreeModel) tree.getModel()).setRoot(root);
        if (!filter.isEmpty()) {
            for (int i = 0; i < tree.getRowCount(); i++) tree.expandRow(i);
        }
        updateButton();
    }

    private VersionCatalog.Entry entryOf(TreePath p) {
        Object node = p.getLastPathComponent();
        if (node instanceof DefaultMutableTreeNode) {
            Object u = ((DefaultMutableTreeNode) node).getUserObject();
            if (u instanceof VersionCatalog.Entry) return (VersionCatalog.Entry) u;
        }
        return null;
    }

    private List<VersionCatalog.Entry> selectedEntries() {
        List<VersionCatalog.Entry> list = new ArrayList<>();
        TreePath[] paths = tree.getSelectionPaths();
        if (paths == null) return list;
        for (TreePath p : paths) {
            VersionCatalog.Entry e = entryOf(p);
            if (e != null) list.add(e);
        }
        return list;
    }

    private void updateButton() {
        downloadButton.setEnabled(!busy && !selectedEntries().isEmpty());
    }

    // ================= download =================

    private void startDownload() {
        final List<VersionCatalog.Entry> list = selectedEntries();
        if (list.isEmpty() || busy) return;

        busy = true;
        downloadButton.setEnabled(false);
        filterField.setEnabled(false);
        tree.setEnabled(false);

        new Thread(() -> {
            VersionDownloader downloader = new VersionDownloader(gameDir, logger);
            int ok = 0;
            int failed = 0;
            for (int i = 0; i < list.size(); i++) {
                final VersionCatalog.Entry entry = list.get(i);
                final int index = i + 1;
                final int n = list.size();
                final String label = String.format(t.apply("vdProgress"), index, n, entry.id);
                SwingUtilities.invokeLater(() -> {
                    statusLabel.setText(label);
                    bar.setIndeterminate(true);
                    bar.setString("");
                });
                try {
                    downloader.download(entry, (done, total, l) -> SwingUtilities.invokeLater(() -> {
                        if (total > 0) {
                            bar.setIndeterminate(false);
                            bar.setValue((int) (100L * done / total));
                            bar.setString(done / 1024 + " / " + total / 1024 + " KB");
                        }
                    }));
                    ok++;
                } catch (Exception ex) {
                    failed++;
                    logger.log(String.format(t.apply("vdError"), entry.id, ex.getMessage()));
                }
            }

            final int okF = ok;
            final int failedF = failed;
            SwingUtilities.invokeLater(() -> {
                busy = false;
                filterField.setEnabled(true);
                tree.setEnabled(true);
                bar.setIndeterminate(false);
                bar.setValue(failedF == 0 ? 100 : 0);
                bar.setString("");
                statusLabel.setText(String.format(t.apply("vdDone"), okF, failedF));
                tree.repaint();
                updateButton();
                if (onChanged != null) onChanged.run();
            });
        }, "version-download").start();
    }

    // ================= rendering =================

    private final class Renderer extends DefaultTreeCellRenderer {
        Renderer() {
            setLeafIcon(null);
            setOpenIcon(null);
            setClosedIcon(null);
        }

        @Override
        public Component getTreeCellRendererComponent(JTree tr, Object value, boolean sel, boolean expanded,
                                                      boolean leaf, int row, boolean hasFocus) {
            super.getTreeCellRendererComponent(tr, value, sel, expanded, leaf, row, hasFocus);
            Object u = value instanceof DefaultMutableTreeNode ? ((DefaultMutableTreeNode) value).getUserObject() : null;
            if (u instanceof CategoryItem) {
                CategoryItem c = (CategoryItem) u;
                setText(c.label + "  (" + c.count + ")");
                setFont(getFont().deriveFont(Font.BOLD));
            } else if (u instanceof VersionCatalog.Entry) {
                VersionCatalog.Entry e = (VersionCatalog.Entry) u;
                boolean installed = VersionDownloader.isInstalled(gameDir, e.id);
                String date = e.releaseTime.length() >= 10 ? e.releaseTime.substring(0, 10) : "";
                setText((installed ? "\u2713  " : "     ") + e.id + (date.isEmpty() ? "" : "    " + date));
                setFont(getFont().deriveFont(Font.PLAIN));
            }
            return this;
        }
    }
}
