import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Finestra per installare un mod loader: si sceglie il loader (Fabric, Forge,
 * NeoForge, Quilt), la versione di gioco e la versione del loader.
 *
 * Per Forge c'e' anche un campo opzionale per aggiungere subito un jar di OptiFine
 * (la combinazione "Forge + OptiFine"): il file viene copiato nelle mods/ dell'istanza
 * appena creata. OptiFine non si scarica da qui perche' il sito ufficiale non offre un
 * link diretto stabile: va scaricato da optifine.net e scelto con "Scegli...".
 */
public final class ModLoaderDialog extends JDialog {

    private static final ModLoaderKind[] KINDS = {
            ModLoaderKind.FORGE, ModLoaderKind.NEOFORGE, ModLoaderKind.FABRIC, ModLoaderKind.QUILT
    };

    private final ModLoaderInstaller installer;
    private final String gameDir;
    private final Function<String, String> t;
    private final ModLoaderInstaller.JavaProvider javaProvider;
    private final Consumer<String> onInstalled;

    private final JComboBox<String> kindBox = new JComboBox<>();
    private final JComboBox<String> gameBox;
    private final JComboBox<ModLoaderInstaller.LoaderEntry> loaderBox = new JComboBox<>();
    private final JLabel optifineLabel;
    private final JTextField optifineField = new JTextField();
    private final JButton optifineBrowse;
    private final JButton installButton;
    private final JButton closeButton;
    private final JLabel statusLabel = new JLabel(" ");
    private final JLabel bigIcon = new JLabel();

    private int loadRequest = 0;   // scarta le risposte di richieste superate da una selezione piu' recente
    private boolean busy = false;

    public ModLoaderDialog(JFrame owner, ModLoaderInstaller installer, String gameDir,
                           String[] installedGameVersions, Function<String, String> t,
                           ModLoaderInstaller.JavaProvider javaProvider, Consumer<String> onInstalled) {
        super(owner, t.apply("loaderTitle"), true);
        this.installer = installer;
        this.gameDir = gameDir;
        this.t = t;
        this.javaProvider = javaProvider;
        this.onInstalled = onInstalled;

        setSize(580, 340);
        setLocationRelativeTo(owner);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) {
                if (!busy) dispose(); // durante l'installazione la finestra non si chiude
            }
        });
        setLayout(new BorderLayout(0, 8));

        for (ModLoaderKind k : KINDS) kindBox.addItem(displayName(k));
        kindBox.setRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                          boolean isSelected, boolean cellHasFocus) {
                JLabel l = (JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (index >= 0 && index < KINDS.length) l.setIcon(LoaderIcon.of(KINDS[index], 20));
                else if (value != null) l.setIcon(LoaderIcon.of(selectedKind(), 20));
                l.setIconTextGap(8);
                return l;
            }
        });
        bigIcon.setBorder(new EmptyBorder(14, 14, 0, 0));
        gameBox = new JComboBox<>(installedGameVersions);
        optifineLabel = new JLabel(t.apply("loaderOptifine"));
        optifineBrowse = new JButton(t.apply("loaderOptifineBrowse"));
        installButton = new JButton(t.apply("loaderInstall"));
        closeButton = new JButton(t.apply("vdClose"));

        optifineField.setEditable(false);

        JPanel form = new JPanel(new GridBagLayout());
        form.setBorder(new EmptyBorder(12, 12, 0, 12));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 0, 4, 8);
        c.anchor = GridBagConstraints.WEST;

        addRow(form, c, 0, new JLabel(t.apply("loaderKind")), kindBox);
        addRow(form, c, 1, new JLabel(t.apply("loaderGameVersion")), gameBox);
        addRow(form, c, 2, new JLabel(t.apply("loaderVersion")), loaderBox);

        JPanel optifineRow = new JPanel(new BorderLayout(6, 0));
        optifineRow.add(optifineField, BorderLayout.CENTER);
        optifineRow.add(optifineBrowse, BorderLayout.EAST);
        addRow(form, c, 3, optifineLabel, optifineRow);
        JPanel top = new JPanel(new BorderLayout());
        top.add(bigIcon, BorderLayout.WEST);
        top.add(form, BorderLayout.CENTER);
        add(top, BorderLayout.NORTH);

        JPanel south = new JPanel(new BorderLayout(0, 6));
        south.setBorder(new EmptyBorder(0, 12, 12, 12));
        south.add(statusLabel, BorderLayout.NORTH);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.add(installButton);
        buttons.add(closeButton);
        south.add(buttons, BorderLayout.SOUTH);
        add(south, BorderLayout.SOUTH);

        kindBox.addActionListener(e -> {
            updateOptifineVisibility();
            reloadLoaders();
        });
        gameBox.addActionListener(e -> reloadLoaders());
        optifineBrowse.addActionListener(e -> chooseOptifine());
        installButton.addActionListener(e -> doInstall());
        closeButton.addActionListener(e -> { if (!busy) dispose(); });

        updateOptifineVisibility();
        reloadLoaders();
        setVisible(true);
    }

    private static void addRow(JPanel form, GridBagConstraints c, int row, JComponent label, JComponent field) {
        c.gridy = row;
        c.gridx = 0; c.weightx = 0; c.fill = GridBagConstraints.NONE;
        form.add(label, c);
        c.gridx = 1; c.weightx = 1; c.fill = GridBagConstraints.HORIZONTAL;
        form.add(field, c);
    }

    private static String displayName(ModLoaderKind k) {
        switch (k) {
            case NEOFORGE: return "NeoForge";
            case FORGE:    return "Forge";
            case FABRIC:   return "Fabric";
            case QUILT:    return "Quilt";
            default:       return k.name();
        }
    }

    private ModLoaderKind selectedKind() {
        int i = kindBox.getSelectedIndex();
        return i >= 0 ? KINDS[i] : ModLoaderKind.FORGE;
    }

    private void updateOptifineVisibility() {
        bigIcon.setIcon(LoaderIcon.of(selectedKind(), 64));
        boolean forge = selectedKind() == ModLoaderKind.FORGE;
        optifineLabel.setVisible(forge);
        optifineField.getParent().setVisible(forge);
    }

    private void chooseOptifine() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("OptiFine (.jar)", "jar"));
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            optifineField.setText(chooser.getSelectedFile().getAbsolutePath());
        }
    }

    private void setBusy(boolean value) {
        busy = value;
        kindBox.setEnabled(!value);
        gameBox.setEnabled(!value);
        loaderBox.setEnabled(!value);
        optifineBrowse.setEnabled(!value);
        closeButton.setEnabled(!value);
    }

    private void reloadLoaders() {
        String game = (String) gameBox.getSelectedItem();
        if (game == null) return;
        ModLoaderKind kind = selectedKind();
        final int request = ++loadRequest;

        loaderBox.removeAllItems();
        statusLabel.setText(t.apply("loaderLoading"));
        installButton.setEnabled(false);

        new Thread(() -> {
            try {
                List<ModLoaderInstaller.LoaderEntry> loaders = installer.listLoaders(kind, game);
                SwingUtilities.invokeLater(() -> {
                    if (request != loadRequest) return;
                    for (ModLoaderInstaller.LoaderEntry l : loaders) loaderBox.addItem(l);
                    installButton.setEnabled(!loaders.isEmpty());
                    statusLabel.setText(loaders.isEmpty() ? t.apply("loaderNone") : " ");
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    if (request != loadRequest) return;
                    statusLabel.setText(t.apply("loaderLoadError") + ex.getMessage());
                });
            }
        }, "loader-list").start();
    }

    private void doInstall() {
        String game = (String) gameBox.getSelectedItem();
        ModLoaderInstaller.LoaderEntry loader = (ModLoaderInstaller.LoaderEntry) loaderBox.getSelectedItem();
        if (game == null || loader == null) return;
        ModLoaderKind kind = selectedKind();

        String optifinePath = kind == ModLoaderKind.FORGE ? optifineField.getText().trim() : "";
        File optifine = optifinePath.isEmpty() ? null : new File(optifinePath);
        if (optifine != null && !optifine.getName().contains(game)) {
            int ok = JOptionPane.showConfirmDialog(this,
                    String.format(t.apply("loaderOptifineMismatch"), optifine.getName(), game),
                    t.apply("loaderTitle"), JOptionPane.YES_NO_OPTION);
            if (ok != JOptionPane.YES_OPTION) return;
        }

        setBusy(true);
        installButton.setEnabled(false);
        statusLabel.setText(t.apply("loaderInstalling"));

        new Thread(() -> {
            try {
                String id = installer.install(kind, game, loader.version, javaProvider);
                boolean optifineAdded = false;
                if (optifine != null) {
                    // mods/ dell'istanza appena creata (per Forge e' sempre un'istanza dedicata)
                    File instance = ModLoaderKind.gameDirFor(gameDir, id);
                    new ModManager(instance.getPath(), msg -> { }).install(optifine, true);
                    optifineAdded = true;
                }
                final boolean withOptifine = optifineAdded;
                SwingUtilities.invokeLater(() -> {
                    statusLabel.setText(t.apply("loaderInstalled") + id
                            + (withOptifine ? t.apply("loaderOptifineAdded") : ""));
                    setBusy(false);
                    installButton.setEnabled(true);
                    if (onInstalled != null) onInstalled.accept(id);
                });
            } catch (IOException | RuntimeException ex) {
                SwingUtilities.invokeLater(() -> {
                    statusLabel.setText(t.apply("loaderInstallError") + ex.getMessage());
                    setBusy(false);
                    installButton.setEnabled(true);
                });
            }
        }, "loader-install").start();
    }
}
