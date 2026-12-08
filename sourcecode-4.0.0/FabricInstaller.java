import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Installa un profilo Fabric per una versione di Minecraft.
 *
 * Fabric non ha un jar proprio: il loader e' una libreria Java con mainClass
 * net.fabricmc.loader.impl.launch.knot.KnotClient (gia' tra i candidati di
 * MinecraftAppletWrapper). L'endpoint ufficiale
 *   /v2/versions/loader/&lt;game&gt;/&lt;loader&gt;/profile/json
 * restituisce un version json GIA' COMPLETO (con inheritsFrom=&lt;game&gt;),
 * che salviamo come versione normale in versions/&lt;id&gt;/ + jar segnaposto
 * vuoto. Include anche FabricInstallDialog (finestra di scelta).
 */
public final class FabricInstaller {

    private static final String META_BASE = "https://meta.fabricmc.net/v2/versions";
    private static final int CONNECT_TIMEOUT_MS = 15000;
    private static final int READ_TIMEOUT_MS = 30000;

    private final String gameDir;
    private final LibraryManager.Logger logger;

    public FabricInstaller(String gameDir, LibraryManager.Logger logger) {
        this.gameDir = gameDir;
        this.logger = logger;
    }

    public static final class LoaderEntry {
        public final String version;
        public final boolean stable;

        LoaderEntry(String version, boolean stable) {
            this.version = version;
            this.stable = stable;
        }

        @Override public String toString() {
            return version + (stable ? "  (stable)" : "  (beta)");
        }
    }

    /** Lista loader Fabric disponibili per una versione di Minecraft. */
    public List<LoaderEntry> listLoaders(String gameVersion) throws IOException {
        String json = httpGetString(META_BASE + "/loader/" + gameVersion);
        List<Object> arr = MinimalJson.asList(MinimalJson.parseObject("{\"x\":" + json + "}").get("x"));
        List<LoaderEntry> result = new ArrayList<>();
        for (Object o : arr) {
            Map<String, Object> obj = MinimalJson.asMap(o);
            Map<String, Object> loader = MinimalJson.asMap(obj.get("loader"));
            String ver = MinimalJson.asString(loader.get("version"));
            boolean stable = Boolean.TRUE.equals(loader.get("stable"));
            if (ver != null) result.add(new LoaderEntry(ver, stable));
        }
        return result;
    }

    /** Scarica il profile json Fabric e lo salva come versione. Ritorna l'id creato. */
    public String install(String gameVersion, String loaderVersion) throws IOException {
        String url = META_BASE + "/loader/" + gameVersion + "/" + loaderVersion + "/profile/json";
        logger.log("Scarico profilo Fabric " + loaderVersion + " per " + gameVersion + " ...");
        String profileJson = httpGetString(url);

        Map<String, Object> parsed = MinimalJson.parseObject(profileJson);
        if (MinimalJson.asString(parsed.get("inheritsFrom")) == null) {
            throw new IOException("Il profilo Fabric non dichiara inheritsFrom (json inatteso)");
        }

        String id = gameVersion + "-fabric-" + loaderVersion;
        File versionsDir = new File(gameDir, "versions");
        File targetDir = new File(versionsDir, id);
        targetDir.mkdirs();
        Files.write(new File(targetDir, id + ".json").toPath(),
                profileJson.getBytes(StandardCharsets.UTF_8));

        File jarFile = new File(versionsDir, id + ".jar");
        if (!jarFile.isFile()) createEmptyJar(jarFile);

        logger.log("Fabric installato: " + id);
        return id;
    }

    private void createEmptyJar(File target) throws IOException {
        try (java.util.zip.ZipOutputStream zos =
                     new java.util.zip.ZipOutputStream(Files.newOutputStream(target.toPath()))) {
            zos.putNextEntry(new java.util.zip.ZipEntry("META-INF/MANIFEST.MF"));
            zos.write("Manifest-Version: 1.0\r\n\r\n".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
    }

    private String httpGetString(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
        conn.setReadTimeout(READ_TIMEOUT_MS);
        conn.setRequestProperty("User-Agent", "MinecraftCMDLauncher/1.0");
        try {
            int code = conn.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code + " su " + url);
            try (InputStream in = conn.getInputStream();
                 ByteArrayOutputStream buffer = new ByteArrayOutputStream()) {
                byte[] data = new byte[8192];
                int read;
                while ((read = in.read(data)) != -1) buffer.write(data, 0, read);
                return buffer.toString("UTF-8");
            }
        } finally {
            conn.disconnect();
        }
    }

    // ================= DIALOG UI =================

    /** Finestra per scegliere versione gioco + loader Fabric e installare. */
    public static final class Dialog extends JDialog {

        private final FabricInstaller installer;
        private final Function<String, String> t;
        private final Runnable onInstalled;
        private final JComboBox<String> gameBox;
        private final JComboBox<LoaderEntry> loaderBox = new JComboBox<>();
        private final JButton installButton;
        private final JLabel statusLabel = new JLabel(" ");
        private final JButton closeButton;

        public Dialog(JFrame owner, FabricInstaller installer, String[] installedGameVersions,
                      Function<String, String> t, Runnable onInstalled) {
            super(owner, t.apply("fabricTitle"), true);
            this.installer = installer;
            this.t = t;
            this.onInstalled = onInstalled;

            setSize(440, 260);
            setLocationRelativeTo(owner);
            setDefaultCloseOperation(DISPOSE_ON_CLOSE);
            setLayout(new BorderLayout(0, 8));

            gameBox = new JComboBox<>(installedGameVersions);
            installButton = new JButton(t.apply("fabricInstall"));
            closeButton = new JButton(t.apply("vdClose"));

            JPanel form = new JPanel(new GridBagLayout());
            form.setBorder(new EmptyBorder(12, 12, 0, 12));
            GridBagConstraints c = new GridBagConstraints();
            c.insets = new Insets(4, 0, 4, 8);
            c.anchor = GridBagConstraints.WEST;
            c.gridx = 0; c.gridy = 0; c.weightx = 0;
            form.add(new JLabel(t.apply("fabricGameVersion")), c);
            c.gridx = 1; c.weightx = 1; c.fill = GridBagConstraints.HORIZONTAL;
            form.add(gameBox, c);
            c.gridy = 1; c.gridx = 0; c.weightx = 0; c.fill = GridBagConstraints.NONE;
            form.add(new JLabel(t.apply("fabricLoaderVersion")), c);
            c.gridx = 1; c.weightx = 1; c.fill = GridBagConstraints.HORIZONTAL;
            form.add(loaderBox, c);
            add(form, BorderLayout.NORTH);

            JPanel south = new JPanel(new BorderLayout(0, 6));
            south.setBorder(new EmptyBorder(0, 12, 12, 12));
            south.add(statusLabel, BorderLayout.NORTH);
            JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
            buttons.add(installButton);
            buttons.add(closeButton);
            south.add(buttons, BorderLayout.SOUTH);
            add(south, BorderLayout.SOUTH);

            gameBox.addActionListener(e -> reloadLoaders());
            installButton.addActionListener(e -> doInstall());
            closeButton.addActionListener(e -> dispose());

            reloadLoaders();
            setVisible(true);
        }

        private void reloadLoaders() {
            String game = (String) gameBox.getSelectedItem();
            if (game == null) return;
            loaderBox.removeAllItems();
            statusLabel.setText(t.apply("fabricLoadingLoaders"));
            installButton.setEnabled(false);
            new Thread(() -> {
                try {
                    List<LoaderEntry> loaders = installer.listLoaders(game);
                    SwingUtilities.invokeLater(() -> {
                        for (LoaderEntry l : loaders) loaderBox.addItem(l);
                        installButton.setEnabled(!loaders.isEmpty());
                        statusLabel.setText(loaders.isEmpty() ? t.apply("fabricNoLoaders") : " ");
                    });
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() ->
                            statusLabel.setText(t.apply("fabricLoadError") + ex.getMessage()));
                }
            }, "fabric-loader-list").start();
        }

        private void doInstall() {
            String game = (String) gameBox.getSelectedItem();
            LoaderEntry loader = (LoaderEntry) loaderBox.getSelectedItem();
            if (game == null || loader == null) return;
            installButton.setEnabled(false);
            statusLabel.setText(t.apply("fabricInstalling"));
            new Thread(() -> {
                try {
                    String id = installer.install(game, loader.version);
                    SwingUtilities.invokeLater(() -> {
                        statusLabel.setText(t.apply("fabricInstalled") + id);
                        if (onInstalled != null) onInstalled.run();
                    });
                } catch (Exception ex) {
                    SwingUtilities.invokeLater(() -> {
                        statusLabel.setText(t.apply("fabricInstallError") + ex.getMessage());
                        installButton.setEnabled(true);
                    });
                }
            }, "fabric-install").start();
        }
    }
}