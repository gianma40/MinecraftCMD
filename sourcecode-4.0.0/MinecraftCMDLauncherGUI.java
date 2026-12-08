import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import javax.swing.border.EmptyBorder;
import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URISyntaxException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

public class MinecraftCMDLauncherGUI extends JFrame {

    private static final String DEFAULT_WINDOWS_JAVA_PATH =
            "C:\\Program Files\\Java\\jdk1.26.0.1\\bin\\java.exe";

    private static final Set<String> LEGACY_OPENGL_JAR_SHA256 = new HashSet<>(Arrays.asList(
            "422f65e0aa0c61173e48815e26ea8713f6e7f38ed1dcf53d323b87d27e77a9d0"
    ));

    // Voci "intestazione" del menu versioni (non selezionabili): una per famiglia di loader.
    // Il valore e' HEADER_PREFIX + nome di ModLoaderKind (es. "\u0001FORGE").
    private static final String HEADER_PREFIX = "\u0001";
    private static final String FABRIC_MAIN = "net.fabricmc.loader.impl.launch.knot.KnotClient";
    private static final String VANILLA_MAIN = "net.minecraft.client.main.Main";

    private static final int STAR_SIZE = 16;
    private static final Icon STAR_ON = new StarIcon(true, STAR_SIZE);
    private static final Icon STAR_OFF = new StarIcon(false, STAR_SIZE);
    private static final Icon STAR_BLANK = StarIcon.spacer(STAR_SIZE);

    private static boolean isHeader(Object o) {
        return o instanceof String && ((String) o).startsWith("\u0001");
    }

    /** Modello che rifiuta la selezione delle intestazioni. */
    private static final class VersionModel extends DefaultComboBoxModel<String> {
        @Override
        public void setSelectedItem(Object item) {
            if (isHeader(item)) return;
            super.setSelectedItem(item);
        }
    }

    private JComboBox<String> versionBox;
    private JComboBox<LangItem> languageBox;
    private JTextField javaPathField;
    private JTextField widthField;
    private JTextField heightField;
    private JTextField usernameField;
    private JCheckBox autoJavaBox;
    private JCheckBox resizableBox;
    private JLabel widthLabel;
    private JLabel heightLabel;
    private JLabel usernameLabel;
    private SkinViewer skinViewer;
    private JLabel skinModelLabel;
    private JLabel skinHintLabel;
    private JButton browseJavaButton;
    private JButton browseSkinButton;
    private JButton downloadVersionsButton;
    private JButton playButton;
    private JComboBox<SkinItem> skinBox;
    private JTextArea logArea;
    private JLabel languageLabel;
    private JLabel versionLabel;
    private JLabel skinLabel;
    private JLabel javaLabel;
    private JPanel gameSection;
    private JPanel javaSection;
    private JPanel windowSection;
    private SegmentedProgressBar progressBar;

    private LauncherPrefs prefs;
    private JComboBox<LauncherPrefs.SortMode> sortModeBox;
    private JButton toggleFavoriteButton;
    private JButton installLoaderButton;
    private ModManager modManager;
    private ModManager.Panel modPanel;
    private ModLoaderInstaller loaderInstaller;

    // profili, account e impostazioni di avvio
    private ProfileStore profileStore;
    private LauncherProfile currentProfile;
    private boolean applyingProfile;
    private AccountStore accountStore;
    private volatile LaunchExtras launchExtras = new LaunchExtras();
    private volatile MicrosoftAuth.Session launchSession;
    private JComboBox<LauncherProfile> profileBox;
    private JButton newProfileButton;
    private JButton deleteProfileButton;
    private JButton skinLibraryButton;
    private JLabel profileLabel;
    private JLabel memoryLabel;
    private JLabel jvmLabel;
    private JCheckBox autoMemoryBox;
    private JSlider memorySlider;
    private JLabel memoryValueLabel;
    private JComboBox<String> jvmPresetBox;
    private JTextField jvmArgsField;
    private JComboBox<String> accountBox;
    private JMenu menuVersion;
    private JMenu menuContent;
    private JMenu menuTools;
    private JMenuItem miRepair, miRemove, miOpenDir, miImport, miModrinth, miModUpdates, miPacks, miLogs, miAccount, miUpdate;
    private JCheckBoxMenuItem miUpdateOnStart;

    /** Impostazioni di un singolo avvio, decise sulla finestra e lette dal thread di lancio. */
    private static final class LaunchExtras {
        List<String> jvmArgs = new ArrayList<>();
        boolean microsoft;
        File gameDir;
    }
    private boolean loadingVersions = false;

    private static final int SEG_LIBS = 0;
    private static final int SEG_NATIVES = 1;
    private static final int SEG_JAVA = 2;
    private static final int SEG_ASSETS = 3;
    private static final int SEG_GAME = 4;

    private static final String SKIN_NONE = "__NONE__";
    private String customSkinPath = null;

    private final String gameDir;
    private final File presetsDir;
    private final File prefsFile;
    private String lang = "it";

    private final Map<String, String> it = new HashMap<>();
    private final Map<String, String> en = new HashMap<>();

    public MinecraftCMDLauncherGUI() {
        buildDictionaries();

        gameDir = resolveGameDir();
        presetsDir = new File(gameDir + File.separator + "skins" + File.separator + "presets");
        prefsFile = new File(gameDir, "launcher.properties");

        prefs = new LauncherPrefs(prefsFile, new File(gameDir, "versions"));
        modManager = new ModManager(gameDir, this::log);
        loaderInstaller = new ModLoaderInstaller(gameDir, this::log);
        profileStore = new ProfileStore(new File(gameDir, "profiles.json"));
        accountStore = new AccountStore(new File(gameDir, "account.json"));
        LoaderIcon.setIconsDir(new File(gameDir, "loader-icons"));

        setTitle("Minecraft CMD Launcher");
        setSize(1220, 800);
        setMinimumSize(new Dimension(1160, 780));
        setLocationRelativeTo(null);
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowClosing(java.awt.event.WindowEvent e) {
                if (currentProfile != null) {
                    saveUiToProfile(currentProfile);
                    profileStore.save();
                }
            }
        });
        setLayout(new BorderLayout());

        languageBox = new JComboBox<>(LANGUAGES);
        languageBox.setRenderer(new LanguageRenderer());
        languageBox.addActionListener(e -> {
            LangItem selected = (LangItem) languageBox.getSelectedItem();
            if (selected == null) return;
            lang = selected.code;
            applyLanguage();
        });

        versionBox = new JComboBox<>(new VersionModel());
        versionBox.setRenderer(new VersionCellRenderer());
        versionBox.addActionListener(e -> {
            if (loadingVersions) return;
            updateToggleFavoriteButton();
            String id = (String) versionBox.getSelectedItem();
            if (id != null) prefs.setDefaultVersion(id);
            syncModsDir();
        });

        sortModeBox = new JComboBox<>(LauncherPrefs.SortMode.values());
        sortModeBox.setRenderer(new SortModeRenderer());
        sortModeBox.setSelectedItem(prefs.getSortMode());
        sortModeBox.setPreferredSize(new Dimension(170, 26));
        sortModeBox.addActionListener(e -> {
            LauncherPrefs.SortMode m = (LauncherPrefs.SortMode) sortModeBox.getSelectedItem();
            if (m != null) {
                prefs.setSortMode(m);
                reloadVersionBox((String) versionBox.getSelectedItem());
            }
        });

        toggleFavoriteButton = new JButton(STAR_OFF);
        toggleFavoriteButton.setPreferredSize(new Dimension(36, 26));
        toggleFavoriteButton.setMargin(new Insets(0, 0, 0, 0));
        toggleFavoriteButton.setFocusPainted(false);
        toggleFavoriteButton.addActionListener(e -> {
            String id = (String) versionBox.getSelectedItem();
            if (id == null) return;
            prefs.toggleFavorite(id);
            reloadVersionBox(id);
            updateToggleFavoriteButton();
        });

        downloadVersionsButton = new JButton();
        downloadVersionsButton.addActionListener(e -> openVersionDownloader());

        installLoaderButton = new JButton();
        installLoaderButton.addActionListener(e -> openLoaderInstaller());

        JPanel sortPanel = new JPanel(new BorderLayout(4, 0));
        sortPanel.add(sortModeBox, BorderLayout.CENTER);
        sortPanel.add(toggleFavoriteButton, BorderLayout.EAST);

        JPanel versionRight = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
        versionRight.add(downloadVersionsButton);
        versionRight.add(installLoaderButton);

        JPanel versionPanel = new JPanel(new BorderLayout(6, 0));
        versionPanel.add(versionBox, BorderLayout.CENTER);
        versionPanel.add(versionRight, BorderLayout.EAST);

        JPanel versionRow = new JPanel(new BorderLayout(6, 0));
        versionRow.add(sortPanel, BorderLayout.WEST);
        versionRow.add(versionPanel, BorderLayout.CENTER);

        javaPathField = new JTextField(guessJavaPath());

        browseJavaButton = new JButton();
        browseJavaButton.addActionListener(e -> chooseJava());

        autoJavaBox = new JCheckBox();
        autoJavaBox.setSelected(true);
        autoJavaBox.addActionListener(e -> updateJavaFieldsEnabled());

        resizableBox = new JCheckBox();

        widthField = new JTextField("854");
        heightField = new JTextField("480");
        widthLabel = new JLabel();

		heightLabel = new JLabel();
		JPanel sizePanel = new JPanel(new GridBagLayout());
		GridBagConstraints sc = new GridBagConstraints();
		sc.gridy = 0;
		sc.fill = GridBagConstraints.HORIZONTAL;
		sc.insets = new Insets(0, 0, 0, 8);
		sc.gridx = 0; sc.weightx = 0; sizePanel.add(widthLabel, sc);
		sc.gridx = 1; sc.weightx = 1; sizePanel.add(widthField, sc);
		sc.gridx = 2; sc.weightx = 0; sizePanel.add(heightLabel, sc);
		sc.gridx = 3; sc.weightx = 1; sizePanel.add(heightField, sc);
		sc.gridx = 4; sc.weightx = 0; sc.insets = new Insets(0, 8, 0, 0); sizePanel.add(resizableBox, sc);
		usernameLabel = new JLabel();
		usernameField = new JTextField("Player");
		skinBox = new JComboBox<>();
		loadSkinBoxItems();
		browseSkinButton = new JButton();
		browseSkinButton.addActionListener(e -> chooseCustomSkin());
		skinLibraryButton = new JButton();
		skinLibraryButton.addActionListener(e -> openSkinLibrary());
		skinBox.addActionListener(e -> updateSkinPreview());
		skinViewer = new SkinViewer();
		// Riga skin: a sinistra l'anteprima 3D (alta), a destra scelta della skin e qualche info.
		JPanel skinControls = new JPanel(new BorderLayout(6, 0));
		skinControls.add(skinBox, BorderLayout.CENTER);
		JPanel skinButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
		skinButtons.add(browseSkinButton);
		skinButtons.add(skinLibraryButton);
		skinControls.add(skinButtons, BorderLayout.EAST);
		skinModelLabel = new JLabel(" ");
		skinHintLabel = new JLabel(" ");
		skinHintLabel.setForeground(Color.GRAY);
		JPanel skinInfo = new JPanel();
		skinInfo.setLayout(new BoxLayout(skinInfo, BoxLayout.Y_AXIS));
		skinInfo.setBorder(new EmptyBorder(8, 2, 0, 0));
		skinInfo.add(skinModelLabel);
		skinInfo.add(Box.createVerticalStrut(4));
		skinInfo.add(skinHintLabel);
		JPanel skinRight = new JPanel(new BorderLayout());
		skinRight.add(skinControls, BorderLayout.NORTH);
		skinRight.add(skinInfo, BorderLayout.CENTER);
		JPanel skinPanel = new JPanel(new BorderLayout(12, 0));
		skinPanel.add(skinViewer, BorderLayout.WEST);
		skinPanel.add(skinRight, BorderLayout.CENTER);
		JPanel javaPanel = new JPanel(new BorderLayout(6, 0));
		javaPanel.add(javaPathField, BorderLayout.CENTER);
		javaPanel.add(browseJavaButton, BorderLayout.EAST);
		languageLabel = new JLabel();
		versionLabel = new JLabel();
		skinLabel = new JLabel();
		javaLabel = new JLabel();
		// Profili
		profileLabel = new JLabel();
		profileBox = new JComboBox<>();
		profileBox.addActionListener(e -> onProfileSelected());
		newProfileButton = new JButton();
		newProfileButton.addActionListener(e -> newProfile());
		deleteProfileButton = new JButton();
		deleteProfileButton.addActionListener(e -> deleteProfile());
		JPanel profileButtons = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 0));
		profileButtons.add(newProfileButton);
		profileButtons.add(deleteProfileButton);
		JPanel profileRow = new JPanel(new BorderLayout(6, 0));
		profileRow.add(profileBox, BorderLayout.CENTER);
		profileRow.add(profileButtons, BorderLayout.EAST);
		// Nome utente + tipo di account
		accountBox = new JComboBox<>(new String[]{"offline", "microsoft"});
		accountBox.setRenderer(new DefaultListCellRenderer() {
		@Override
		public Component getListCellRendererComponent(JList<?> list, Object value, int index,
		boolean isSelected, boolean cellHasFocus) {
		JLabel l = (JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
		l.setText(accountDisplay((String) value));
		return l;
		}
		});
		accountBox.addActionListener(e -> onAccountModeChanged());
		JPanel userRow = new JPanel(new BorderLayout(6, 0));
		userRow.add(usernameField, BorderLayout.CENTER);
		userRow.add(accountBox, BorderLayout.EAST);
		// Memoria e argomenti JVM
		memoryLabel = new JLabel();
		jvmLabel = new JLabel();
		autoMemoryBox = new JCheckBox();
		memorySlider = new JSlider(JvmSettings.MIN_MB, Math.max(JvmSettings.MIN_MB + JvmSettings.STEP_MB, JvmSettings.maxMb()),
		JvmSettings.recommendedMb());
		memoryValueLabel = new JLabel();
		memoryValueLabel.setPreferredSize(new Dimension(80, 20));
		autoMemoryBox.addActionListener(e -> updateMemoryUi());
		memorySlider.addChangeListener(e -> updateMemoryUi());
		JPanel memoryPanel = new JPanel(new BorderLayout(8, 0));
		memoryPanel.add(autoMemoryBox, BorderLayout.WEST);
		memoryPanel.add(memorySlider, BorderLayout.CENTER);
		memoryPanel.add(memoryValueLabel, BorderLayout.EAST);
		jvmPresetBox = new JComboBox<>(new String[]{"none", "perf"});
		jvmPresetBox.setRenderer(new DefaultListCellRenderer() {
		@Override
		public Component getListCellRendererComponent(JList<?> list, Object value, int index,
		boolean isSelected, boolean cellHasFocus) {
		JLabel l = (JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
		l.setText(t("none".equals(value) ? "jvmPresetNone" : "jvmPresetPerf"));
		return l;
		}
		});
		jvmArgsField = new JTextField();
		jvmPresetBox.addActionListener(e -> {
		if (applyingProfile) return;
		if ("perf".equals(jvmPresetBox.getSelectedItem())) jvmArgsField.setText(JvmSettings.PRESET_PERFORMANCE);
		else if (JvmSettings.PRESET_PERFORMANCE.equals(jvmArgsField.getText().trim())) jvmArgsField.setText("");
		});
		JPanel jvmPanel = new JPanel(new BorderLayout(6, 0));
		jvmPanel.add(jvmPresetBox, BorderLayout.WEST);
		jvmPanel.add(jvmArgsField, BorderLayout.CENTER);
		gameSection = new JPanel(new GridBagLayout());
		addRow(gameSection, 0, profileLabel, profileRow);
		addRow(gameSection, 1, languageLabel, languageBox);
		addRow(gameSection, 2, versionLabel, versionRow);
		addRow(gameSection, 3, usernameLabel, userRow);
		addRow(gameSection, 4, skinLabel, skinPanel);
		// nella riga alta dell'anteprima, etichetta e controlli stanno in alto (non centrati in verticale)
		GridBagLayout gameGrid = (GridBagLayout) gameSection.getLayout();
		for (JComponent comp : new JComponent[]{skinLabel, skinPanel}) {
		GridBagConstraints gc = gameGrid.getConstraints(comp);
		gc.anchor = GridBagConstraints.NORTHWEST;
		gc.insets = new Insets(comp == skinLabel ? 8 : 3, gc.insets.left, 3, gc.insets.right);
		gameGrid.setConstraints(comp, gc);
		}
		javaSection = new JPanel(new GridBagLayout());
		addRow(javaSection, 0, null, autoJavaBox);
		addRow(javaSection, 1, javaLabel, javaPanel);
		addRow(javaSection, 2, memoryLabel, memoryPanel);
		addRow(javaSection, 3, jvmLabel, jvmPanel);
		windowSection = new JPanel(new GridBagLayout());
		addRow(windowSection, 0, null, sizePanel);
		modPanel = new ModManager.Panel(modManager, this::t, this::log);
		logArea = new JTextArea();
		logArea.setEditable(false);
		logArea.setLineWrap(true);
		logArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
		logArea.setBackground(new Color(0x1E1F22));
		logArea.setForeground(new Color(0xD7DAE0));
		logArea.setMargin(new Insets(6, 8, 6, 8));
		JScrollPane logScroll = new JScrollPane(logArea);
		logScroll.setBorder(BorderFactory.createCompoundBorder(
		new EmptyBorder(2, 12, 2, 12),
		BorderFactory.createLineBorder(new Color(0, 0, 0, 50))));
		progressBar = new SegmentedProgressBar(
		new String[]{"", "", "", "", ""},
		new int[]{18, 8, 14, 38, 22});
		playButton = new AccentButton();
		playButton.addActionListener(e -> launch());
		JPanel bottom = new JPanel(new BorderLayout(0, 10));
		bottom.setBorder(new EmptyBorder(8, 12, 12, 12));
		bottom.add(progressBar, BorderLayout.CENTER);
		bottom.add(playButton, BorderLayout.SOUTH);
		// ---- Layout a due colonne:
		// ----   sinistra: Gioco, Java, Finestra   |   destra: Mod (oscurata con le versioni vanilla)
		// ----   in basso a tutta larghezza: log, barra di avanzamento, Gioca.
		JPanel gameWrap = new JPanel(new BorderLayout());
		gameWrap.setBorder(new EmptyBorder(10, 12, 8, 6));
		gameWrap.add(gameSection, BorderLayout.CENTER);
		JPanel javaWindow = new JPanel(new GridBagLayout());
		javaWindow.setBorder(new EmptyBorder(0, 12, 0, 6));
		GridBagConstraints c = new GridBagConstraints();
		c.gridx = 0;
		c.weightx = 1;
		c.fill = GridBagConstraints.HORIZONTAL;
		c.insets = new Insets(0, 0, 8, 0);
		c.gridy = 0;
		javaWindow.add(javaSection, c);
		JPanel leftTop = new JPanel(new BorderLayout());
		leftTop.add(gameWrap, BorderLayout.NORTH);
		leftTop.add(javaWindow, BorderLayout.CENTER);
		// Larghezza fissa della colonna sinistra: la sezione Gioco sta comoda in ~760 px.
		JPanel leftCol = new JPanel(new BorderLayout()) {
		@Override public Dimension getPreferredSize() {
		return new Dimension(760, super.getPreferredSize().height);
		}
		};
		leftCol.add(leftTop, BorderLayout.NORTH);
		JPanel modWrap = new JPanel(new BorderLayout(0, 8));
		modWrap.setBorder(new EmptyBorder(10, 6, 8, 12));
		modWrap.add(modPanel, BorderLayout.CENTER);
		modWrap.add(windowSection, BorderLayout.SOUTH);
		JPanel topArea = new JPanel(new BorderLayout());
		topArea.add(leftCol, BorderLayout.WEST);
		topArea.add(modWrap, BorderLayout.CENTER);
		logScroll.setPreferredSize(new Dimension(400, 90));
		JPanel south = new JPanel(new BorderLayout());
		south.add(logScroll, BorderLayout.CENTER);
		south.add(bottom, BorderLayout.SOUTH);
		JPanel playTab = new JPanel(new BorderLayout());
		playTab.add(topArea, BorderLayout.CENTER);
		playTab.add(south, BorderLayout.SOUTH);
		add(playTab, BorderLayout.CENTER);
		setJMenuBar(buildMenuBar());
		applyLanguage();
		updateJavaFieldsEnabled();
		loadPrefs();
		initProfiles();
		updateSkinPreview();
		if (!LauncherInfo.GITHUB_REPO.isEmpty() && !"false".equals(prefs.get("updateCheck", "true"))) {
		checkLauncherUpdate(true);
		}
		log(t("logGameDirDetected") + gameDir);
		log(t("logOsDetected") + System.getProperty("os.name"));
		setVisible(true);
		}
		// ================= UI: helper =================
		private void updateJavaFieldsEnabled() {
		boolean manual = !autoJavaBox.isSelected();
		javaPathField.setEnabled(manual);
		browseJavaButton.setEnabled(manual);
		}
		private static void addRow(JPanel panel, int row, JLabel label, JComponent field) {
		GridBagConstraints c = new GridBagConstraints();
		c.gridy = row;
		c.insets = new Insets(3, 0, 3, 0);
		c.fill = GridBagConstraints.HORIZONTAL;
		c.anchor = GridBagConstraints.WEST;
		if (label == null) {
		c.gridx = 0;
		c.gridwidth = 2;
		c.weightx = 1;
		panel.add(field, c);
		return;
		}
		label.setPreferredSize(new Dimension(110, 24));
		c.gridx = 0;
		c.weightx = 0;
		c.insets = new Insets(3, 0, 3, 10);
		panel.add(label, c);
		c.gridx = 1;
		c.weightx = 1;
		c.insets = new Insets(3, 0, 3, 0);
		panel.add(field, c);
		}
		private static void setSectionTitle(JPanel section, String title) {
		section.setBorder(BorderFactory.createCompoundBorder(
		BorderFactory.createTitledBorder(title),
		new EmptyBorder(2, 8, 6, 8)));
		}
		// ================= VERSIONI: sort / preferiti =================
		
		 private void reloadVersionBox(String selectId) {
        File dir = new File(gameDir, "versions");
        File[] files = dir.listFiles((d, name) -> name.endsWith(".jar"));
        Map<ModLoaderKind, List<String>> groups = new java.util.EnumMap<>(ModLoaderKind.class);
        if (files != null) {
            for (File f : files) {
                groups.computeIfAbsent(ModLoaderKind.detect(f.getName()), k -> new ArrayList<>()).add(f.getName());
            }
        }

        String toSelect = selectId != null ? selectId : prefs.getDefaultVersion();

        loadingVersions = true; // niente salvataggi/ricalcoli a ogni addItem
        try {
            versionBox.removeAllItems();
            // L'ordinamento scelto (nome/data/preferite) vale dentro ogni gruppo.
            for (ModLoaderKind kind : ModLoaderKind.values()) {
                List<String> group = groups.get(kind);
                if (group == null || group.isEmpty()) continue;
                versionBox.addItem(HEADER_PREFIX + kind.name());
                for (String s : prefs.sortVersions(group)) versionBox.addItem(s);
            }

            int found = -1;
            int first = -1;
            for (int i = 0; i < versionBox.getItemCount(); i++) {
                String item = versionBox.getItemAt(i);
                if (isHeader(item)) continue;
                if (first < 0) first = i;
                if (item.equals(toSelect)) {
                    found = i;
                    break;
                }
            }
            int index = found >= 0 ? found : first;
            if (index >= 0) versionBox.setSelectedIndex(index);
        } finally {
            loadingVersions = false;
        }

        updateToggleFavoriteButton();
        syncModsDir();
    }

    /** Punta il gestore mod alla cartella del loader selezionato (mods/ condivisa oppure istanza). */
    private void syncModsDir() {
        if (modManager == null) return;
        String id = versionBox == null ? null : (String) versionBox.getSelectedItem();
        modManager.setBaseDir(id == null || isHeader(id)
                ? new File(gameDir) : resolveGameDirFor(id));
        if (modPanel != null) {
            updateModDim();
            modPanel.refresh();
        }
    }

    /** Le mod servono solo con un loader: con una versione vanilla (o nessuna) il pannello e' oscurato. */
    private void updateModDim() {
        if (modPanel == null) return;
        String id = versionBox == null ? null : (String) versionBox.getSelectedItem();
        boolean vanilla = id == null || isHeader(id) || ModLoaderKind.detect(id) == ModLoaderKind.VANILLA;
        modPanel.setDimmed(vanilla, t("modDimmed"));
    }

    private void updateToggleFavoriteButton() {
        String id = (String) versionBox.getSelectedItem();
        boolean fav = id != null && prefs.isFavorite(id);
        toggleFavoriteButton.setIcon(fav ? STAR_ON : STAR_OFF);
    }

    private final class VersionCellRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                      boolean isSelected, boolean cellHasFocus) {
            JLabel l = (JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            l.setIcon(null);

            if (isHeader(value)) {
                ModLoaderKind headerKind = ModLoaderKind.valueOf(((String) value).substring(HEADER_PREFIX.length()));
                l.setText(t(headerKind.groupKey));
                l.setIcon(LoaderIcon.of(headerKind, 16));
                l.setFont(l.getFont().deriveFont(Font.BOLD));
                l.setForeground(new Color(0x4B5563));
                l.setBackground(new Color(0xE3E7ED));
                l.setBorder(new EmptyBorder(2, 4, 2, 4));
                return l;
            }

            if (value instanceof String) {
                String id = (String) value;
                boolean fav = prefs.isFavorite(id);
                l.setText(id);
                l.setIcon(fav ? STAR_ON : STAR_BLANK);
                l.setIconTextGap(6);
                // nel menu aperto le versioni sono rientrate sotto la loro intestazione
                l.setBorder(new EmptyBorder(0, index >= 0 ? 10 : 0, 0, 0));
                if (fav && !isSelected) {
                    l.setForeground(new Color(0x8A6A00));
                }
            }
            return l;
        }
    }

    private final class SortModeRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                      boolean isSelected, boolean cellHasFocus) {
            JLabel l = (JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            if (value instanceof LauncherPrefs.SortMode) {
                LauncherPrefs.SortMode m = (LauncherPrefs.SortMode) value;
                l.setText("en".equals(lang) ? m.labelEn : m.labelIt);
            }
            return l;
        }
    }

    private void openLoaderInstaller() {
        File dir = new File(gameDir, "versions");
        File[] files = dir.listFiles((d, name) -> name.endsWith(".jar"));
        List<String> versions = new ArrayList<>();
        if (files != null) {
            for (File f : files) {
                // si parte sempre da una versione vanilla: i profili dei loader non si "re-installano" sopra
                if (ModLoaderKind.detect(f.getName()) != ModLoaderKind.VANILLA) continue;
                versions.add(f.getName().replaceFirst("(?i)\\.jar$", ""));
            }
        }
        if (versions.isEmpty()) {
            JOptionPane.showMessageDialog(this, t("fabricNoInstalledGames"));
            return;
        }
        versions.sort(String.CASE_INSENSITIVE_ORDER);

        new ModLoaderDialog(this, loaderInstaller, gameDir, versions.toArray(new String[0]),
                this::t, this::javaForInstaller,
                newId -> {
                    prefs.invalidateReleaseTimes();
                    reloadVersionBox(newId + ".jar");
                });
    }

    /**
     * Java con cui girano gli installer Forge/NeoForge: quello che userebbe il gioco
     * (runtime Mojang del componente richiesto dalla versione vanilla), altrimenti il
     * java scelto a mano nel launcher.
     */
    private File javaForInstaller(String gameVersion) throws IOException {
        if (autoJavaBox.isSelected()) {
            try {
                String component = "jre-legacy";
                File flat = new File(gameDir + File.separator + "versions" + File.separator + gameVersion + ".json");
                File sub = new File(gameDir + File.separator + "versions" + File.separator + gameVersion
                        + File.separator + gameVersion + ".json");
                File json = flat.isFile() ? flat : sub;
                if (json.isFile()) {
                    Map<String, Object> obj = MinimalJson.parseObject(new String(
                            java.nio.file.Files.readAllBytes(json.toPath()), java.nio.charset.StandardCharsets.UTF_8));
                    String c = MinimalJson.asString(MinimalJson.asMap(obj.get("javaVersion")).get("component"));
                    if (c != null && !c.isEmpty()) component = c;
                }
                return new JavaRuntimeManager(gameDir, this::log).resolve(component, (done, total, label) -> { });
            } catch (Exception e) {
                log(String.format(t("logJavaFallback"), e.getMessage()));
            }
        }
        String manual = javaPathField.getText().trim();
        return new File(manual.isEmpty() ? "java" : manual);
    }

    // ================= UI: lingue + bandiere =================

    private static final class LangItem {
        final String code;
        final String name;
        final Icon flag;

        LangItem(String code, String name, String country) {
            this.code = code;
            this.name = name;
            this.flag = new FlagIcon(country, 24);
        }

        @Override
        public String toString() {
            return name;
        }
    }

    private static final LangItem[] LANGUAGES = {
            new LangItem("it", "Italiano", "it"),
            new LangItem("en", "English", "gb"),
    };

    private static final class LanguageRenderer extends DefaultListCellRenderer {
        @Override
        public Component getListCellRendererComponent(JList<?> list, Object value, int index,
                                                      boolean isSelected, boolean cellHasFocus) {
            JLabel label = (JLabel) super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
            if (value instanceof LangItem) {
                LangItem item = (LangItem) value;
                label.setText(item.name);
                label.setIcon(item.flag);
                label.setIconTextGap(10);
            }
            return label;
        }
    }

    private static final class AccentButton extends JButton {
        private static final Color BASE = new Color(0x2F9E44);

        AccentButton() {
            setContentAreaFilled(false);
            setBorderPainted(false);
            setFocusPainted(false);
            setOpaque(false);
            setRolloverEnabled(true);
            setFont(getFont().deriveFont(Font.BOLD, 17f));
            setPreferredSize(new Dimension(100, 46));
            setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            try {
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

                Color fill;
                if (!isEnabled()) fill = new Color(0x9AA3AF);
                else if (getModel().isPressed()) fill = BASE.darker();
                else if (getModel().isRollover()) fill = BASE.brighter();
                else fill = BASE;

                g2.setColor(fill);
                g2.fillRoundRect(0, 0, getWidth(), getHeight(), 14, 14);

                g2.setFont(getFont());
                FontMetrics fm = g2.getFontMetrics();
                String text = getText();
                g2.setColor(Color.WHITE);
                g2.drawString(text,
                        (getWidth() - fm.stringWidth(text)) / 2,
                        (getHeight() - fm.getHeight()) / 2 + fm.getAscent());
            } finally {
                g2.dispose();
            }
        }
    }

    private void buildDictionaries() {
        it.put("vdOpenButton", "Scarica versioni...");
        it.put("vdTitle", "Scarica versioni");
        it.put("vdFilter", "Cerca:");
        it.put("vdDownload", "Scarica selezionate");
        it.put("vdClose", "Chiudi");
        it.put("vdLoading", "Lettura dei manifest Mojang...");
        it.put("vdLoaded", "%d versioni disponibili. Selezionane una o piu' (doppio clic = scarica).");
        it.put("vdLoadError", "Impossibile leggere i manifest: ");
        it.put("vdProgress", "Scarico %d/%d: %s");
        it.put("vdDone", "Completato: %d scaricate, %d errori.");
        it.put("vdError", "Errore nel download di %s: %s");
        it.put("browseJava", "Scegli Java");
        it.put("resizable", "Finestra ridimensionabile");
        it.put("logResolvingLibraries", "Risoluzione librerie dal manifest Mojang in corso...");
        it.put("logLibraryResolveError", "ERRORE nel download delle librerie, avvio annullato: ");
        it.put("logResolvingAssets", "Verifica/download degli asset (texture, suoni...) in corso...");
        it.put("logAssetResolveError", "ERRORE nel download degli asset, avvio annullato: ");
        it.put("widthLabel", "Larghezza:");
        it.put("heightLabel", "Altezza:");
        it.put("play", "Gioca");
        it.put("chooseJavaDialogTitle", "Seleziona eseguibile Java");
        it.put("logGameDirDetected", "Cartella di gioco rilevata: ");
        it.put("logOsDetected", "Sistema operativo rilevato: ");
        it.put("logLaunchHeader", "=== AVVIO ===");
        it.put("logJar", "Jar: ");
        it.put("logEntry", "Entry: ");
        it.put("logDimensions", "Dimensioni: ");
        it.put("logResizableSuffix", " (ridimensionabile: ");
        it.put("logInvalidDimension", "Valore dimensione non valido (\"%s\"), uso default %d");
        it.put("logRubyDungDetected", "Rilevata classe RubyDung nel jar (%s): avvio diretto senza applet.");
        it.put("logJarReadError", "Impossibile leggere il jar \"%s\": %s");
        it.put("logError", "ERRORE: ");
        it.put("usernameLabel", "Nome utente:");
        it.put("logInvalidUsername", "Nome utente non valido o vuoto, uso \"Player\".");
        it.put("skinNone", "Nessuna (Steve/Alex di default)");
        it.put("skinBrowse", "Sfoglia file...");
        it.put("skinCustomLabel", "File personalizzato: ");
        it.put("chooseSkinDialogTitle", "Scegli un'immagine di skin (PNG)");
        it.put("skinInvalidFile", "Il file scelto non e' un'immagine PNG valida.");
        it.put("logSkinApplying", "Applicazione skin personalizzata in corso...");
        it.put("logSkinError", "ATTENZIONE: skin personalizzata non applicata: ");
        it.put("languageLabel", "Lingua:");
        it.put("versionLabel", "Versione:");
        it.put("skinLabel", "Skin:");
        it.put("javaLabel", "Java:");
        it.put("secGame", "Gioco");
        it.put("secJava", "Java");
        it.put("secWindow", "Finestra");
        it.put("segLibraries", "Librerie");
        it.put("segNatives", "Natives");
        it.put("segAssets", "Assets");
        it.put("segGame", "Avvio gioco");
        it.put("progIdle", "Pronto");
        it.put("progManifest", "Lettura del manifest Mojang...");
        it.put("progLibraries", "Scaricamento librerie... %d/%d  %s");
        it.put("progNatives", "Scaricamento natives... %d/%d  %s");
        it.put("progAssets", "Scaricamento assets (texture, suoni...)...");
        it.put("progGameStarting", "Avvio del gioco...");
        it.put("progGameLoading", "Caricamento del gioco... (%d/%d)");
        it.put("progGameReady", "Gioco avviato");
        it.put("progGameCrashed", "Il gioco si e' chiuso con errore (codice %d)");
        it.put("progFailed", "Errore: avvio annullato");
        it.put("autoJava", "Java automatico (come il launcher ufficiale)");
        it.put("autoJavaTooltip", "Scarica e usa il Java giusto per la versione scelta (Java 8 per le versioni vecchie, ecc.), senza usare quello del PC.");
        it.put("segJava", "Java");
        it.put("progJava", "Scaricamento Java... %d/%d MB");
        it.put("logJavaRuntime", "La versione richiede il runtime Java \"%s\" (Java %d).");
        it.put("logJavaUsing", "Uso Java: ");
        it.put("logClassTooNew", "ATTENZIONE: %s e' compilata per Java %d ma il gioco girera' con Java %d (UnsupportedClassVersionError). Ricompila con Compila.bat (compila la classe per Java 8).");
        it.put("logJavaFallback", "ATTENZIONE: Java automatico non disponibile (%s): uso il Java scelto a mano.");
        it.put("logParentJar", "Aggiungo al classpath il jar della versione parent: ");
        it.put("logParentJarMissing", "ATTENZIONE: il jar della versione parent \"%s\" non esiste. Fabric/Forge non trovera' il gioco. Scarica prima la versione vanilla con \"Scarica versioni...\".");

        it.put("verGroupVanilla", "Vanilla");
        it.put("verGroupFabric", "Fabric");
        it.put("modDimmed", "Le mod servono con un loader\n(Forge, NeoForge, Fabric, Quilt).\nSeleziona una di queste versioni.");
        it.put("skinCheckLoaded", "Skin: il gioco ha caricato il resource pack della skin.");
        it.put("skinCheckMissing", "ATTENZIONE: il gioco NON ha attivato il resource pack della skin. Dal log del gioco:");
        it.put("skinModelClassic", "Modello: classico (braccia da 4 px)");
        it.put("skinModelSlim", "Modello: slim (braccia da 3 px)");
        it.put("skinDragHint", "Trascina l'anteprima col mouse per ruotarla.");
        it.put("profileLabel", "Profilo:");
        it.put("profileNew", "Nuovo...");
        it.put("profileDelete", "Elimina");
        it.put("profileDefaultName", "Predefinito");
        it.put("profileNewTitle", "Nuovo profilo");
        it.put("profileNameLabel", "Nome del profilo (parte da una copia di quello attuale):");
        it.put("profileNewName", "Nuovo profilo");
        it.put("profileDedicated", "Cartella di gioco separata (mod e impostazioni solo per questo profilo)");
        it.put("profileConfirmDelete", "Eliminare il profilo \"%s\"? Mod e cartelle del gioco non vengono cancellate.");
        it.put("profileLast", "Non si puo' eliminare l'ultimo profilo.");
        it.put("memoryLabel", "Memoria:");
        it.put("memoryAuto", "Auto");
        it.put("memoryAutoValue", "automatica");
        it.put("memoryTotalRam", "RAM del computer: %d MB");
        it.put("jvmLabel", "Argomenti JVM:");
        it.put("jvmPresetNone", "Nessun preset");
        it.put("jvmPresetPerf", "Prestazioni (G1GC)");
        it.put("accountOffline", "Offline");
        it.put("accountMicrosoft", "Microsoft");
        it.put("accountNeedLogin", "Accedi prima all'account Microsoft dal menu Strumenti > Account Microsoft.");
        it.put("skinLibrary", "Archivio...");
        it.put("noVersionSelected", "Seleziona prima una versione.");
        it.put("logMsRefreshing", "Rinnovo la sessione Microsoft...");
        it.put("logMsAs", "Accesso effettuato come: ");
        it.put("logMsError", "Errore account Microsoft: ");
        it.put("menuVersion", "Versione");
        it.put("menuRepair", "Ripara versione selezionata...");
        it.put("menuRemove", "Rimuovi versione selezionata...");
        it.put("menuOpenGameDir", "Apri cartella di gioco");
        it.put("menuImportPack", "Importa modpack (.mrpack)...");
        it.put("menuContent", "Contenuti");
        it.put("menuModrinth", "Cerca su Modrinth...");
        it.put("menuModUpdates", "Aggiornamenti mod...");
        it.put("menuPacks", "Resource pack e shader...");
        it.put("menuTools", "Strumenti");
        it.put("menuLogs", "Log del gioco...");
        it.put("menuAccount", "Account Microsoft...");
        it.put("menuUpdate", "Controlla aggiornamenti del launcher");
        it.put("menuUpdateOnStart", "Controlla gli aggiornamenti all'avvio");
        it.put("repairTitle", "Ripara");
        it.put("repairRunning", "Verifico jar, librerie, natives e asset...");
        it.put("repairDone", "Fatto: la versione e' stata verificata.");
        it.put("repairError", "Errore: ");
        it.put("removeConfirm", "Rimuovere la versione <b>%s</b>?<br>Spazio liberato: %s.<br>Librerie e asset sono condivisi e restano.");
        it.put("removeDependents", "Attenzione: queste versioni dipendono da questa e non partirebbero piu':");
        it.put("removeInstanceAlso", "Elimina anche la cartella dell'istanza (mod e config, %s). I mondi condivisi NON vengono toccati.");
        it.put("importTitle", "Importa modpack");
        it.put("importRunning", "Importazione in corso...");
        it.put("importDone", "Modpack \"%s\" importato: trovi il nuovo profilo nell'elenco.");
        it.put("importError", "Errore importazione: ");
        it.put("updateNotConfigured", "Il repository GitHub non e' configurato.\nImposta GITHUB_REPO in LauncherInfo.java (es. \"utente/repo\") e ricompila.");
        it.put("updateNone", "Sei aggiornato (versione %s).");
        it.put("updateAvailable", "<html>Nuova versione disponibile: <b>%s</b> (hai la %s).</html>");
        it.put("updateInstall", "Scarica e installa");
        it.put("updateLater", "Piu' tardi");
        it.put("updateDownloading", "Scarico l'aggiornamento...");
        it.put("updateInstalled", "Aggiornamento installato (%d file). Riavvia il launcher per usare la nuova versione.");
        it.put("updateError", "Errore aggiornamento: ");
        it.put("logViewerTitle", "Log del gioco");
        it.put("logViewerOnlyProblems", "Solo problemi");
        it.put("logViewerCopy", "Copia");
        it.put("logViewerNone", "Nessun log trovato in questa cartella di gioco. Avvia prima il gioco.");
        it.put("logViewerNoProblems", "Nessun errore o avviso nel log.");
        it.put("mrTitle", "Cerca su Modrinth");
        it.put("mrSearch", "Cerca");
        it.put("mrInstall", "Installa");
        it.put("mrFor", "Per Minecraft ");
        it.put("mrType_mod", "Mod");
        it.put("mrType_resourcepack", "Resource pack");
        it.put("mrType_shader", "Shader");
        it.put("mrNeedLoader", "Le mod servono con un loader: seleziona una versione Fabric, Forge, NeoForge o Quilt.");
        it.put("mrSearching", "Ricerca in corso...");
        it.put("mrNoResults", "Nessun risultato per questa versione.");
        it.put("mrError", "Errore: ");
        it.put("mrInstalling", "Installo ");
        it.put("mrAlreadyThere", "Gia' installato.");
        it.put("mrInstalled", "Installato: ");
        it.put("muTitle", "Aggiornamenti mod");
        it.put("muNew", "Nuova versione");
        it.put("muUpdate", "Aggiorna selezionate");
        it.put("muChecking", "Controllo le mod installate su Modrinth...");
        it.put("muNone", "Tutte le mod riconosciute sono aggiornate.");
        it.put("muFound", "Aggiornamenti disponibili: %d");
        it.put("muUpdating", "Aggiorno...");
        it.put("muDone", "Aggiornate: %d (le vecchie sono in mods-backup).");
        it.put("ctTitle", "Resource pack e shader");
        it.put("ctSize", "Dimensione");
        it.put("ctSearchModrinth", "Cerca su Modrinth...");
        it.put("ctNoteResource", "Le modifiche valgono dal prossimo avvio del gioco. La cartella e' condivisa tra tutte le istanze.");
        it.put("ctNoteShader", "Gli shader si scelgono poi in gioco (Iris o OptiFine). La cartella e' condivisa tra tutte le istanze.");
        it.put("ctConfirmRemove", "Eliminare \"%s\"?");
        it.put("slTitle", "Archivio skin");
        it.put("slUse", "Usa questa skin");
        it.put("slAddFile", "Aggiungi da file...");
        it.put("slDownload", "Scarica");
        it.put("slPremiumName", "Scarica dal nome di un account premium:");
        it.put("slCopySet", "Copia /skin set <nome>");
        it.put("slCopyUrl", "Copia /skin url <link>...");
        it.put("slSkinsRestorerHint", "I comandi /skin funzionano solo sui server con SkinsRestorer.");
        it.put("slDownloading", "Scarico...");
        it.put("slDownloaded", "Scaricata: ");
        it.put("slAskUrl", "Link diretto al PNG della skin:");
        it.put("slCopied", "Copiato: ");
        it.put("acTitle", "Account Microsoft");
        it.put("acHelp", "Per giocare online con il tuo account serve il Client ID di un'app Azure gratuita:\n1) portal.azure.com > Registrazioni app > Nuova registrazione\n2) Tipi di account: \"Solo account Microsoft personali\"\n3) Autenticazione > \"Consenti flussi client pubblici\": Si\n4) Copia l'ID applicazione (client) qui sotto.\nNota: Mojang approva le app nuove a mano; finche' non e' approvata l'accesso puo' rispondere \"Invalid app registration\".");
        it.put("acClientId", "Client ID:");
        it.put("acStatus", "Stato:");
        it.put("acLogin", "Accedi");
        it.put("acLogout", "Esci");
        it.put("acLoggedAs", "connesso come ");
        it.put("acNotLoggedIn", "non connesso");
        it.put("acBadClientId", "Il Client ID deve essere un UUID (36 caratteri).");
        it.put("acContacting", "Contatto Microsoft...");
        it.put("acEnterCode", "Inserisci il codice (copiato negli appunti) su");
        it.put("acOk", "Accesso completato.");
        it.put("acError", "Errore: ");
        it.put("modFolder", "Cartella mod: ");
        it.put("modOpenFolder", "Apri cartella");
        it.put("verGroupForge", "Forge");
        it.put("verGroupNeoForge", "NeoForge");
        it.put("verGroupQuilt", "Quilt");
        it.put("verGroupOther", "Altri / Other");
        it.put("installLoader", "Installa loader...");
        it.put("loaderTitle", "Installa mod loader");
        it.put("loaderKind", "Mod loader:");
        it.put("loaderGameVersion", "Versione di gioco:");
        it.put("loaderVersion", "Versione loader:");
        it.put("loaderInstall", "Installa");
        it.put("loaderLoading", "Lettura versioni disponibili...");
        it.put("loaderNone", "Nessuna versione di questo loader per questa versione di gioco.");
        it.put("loaderLoadError", "Impossibile leggere le versioni: ");
        it.put("loaderInstalling", "Installazione in corso (Forge/NeoForge possono richiedere alcuni minuti)...");
        it.put("loaderInstalled", "Installato: ");
        it.put("loaderInstallError", "Errore installazione: ");
        it.put("loaderOptifine", "OptiFine (.jar, opzionale):");
        it.put("loaderOptifineBrowse", "Scegli...");
        it.put("loaderOptifineMismatch", "Il file \"%s\" non sembra per Minecraft %s. Aggiungerlo comunque?");
        it.put("loaderOptifineAdded", " + OptiFine aggiunto alle mod");
        it.put("secMods", "Mod");
        it.put("modColName", "Nome");
        it.put("modColVersion", "Versione");
        it.put("toggleFavoriteTooltip", "Aggiungi/rimuovi la versione selezionata dai preferiti");
        it.put("installFabric", "Installa Fabric...");
        it.put("tabPlay", "Gioca");
        it.put("tabMods", "Mod");
        it.put("fabricTitle", "Installa Fabric");
        it.put("fabricGameVersion", "Versione di gioco:");
        it.put("fabricLoaderVersion", "Versione loader:");
        it.put("fabricInstall", "Installa");
        it.put("fabricInstalling", "Download profilo Fabric...");
        it.put("fabricInstalled", "Installato: ");
        it.put("fabricInstallError", "Errore installazione: ");
        it.put("fabricLoadingLoaders", "Lettura loader Fabric disponibili...");
        it.put("fabricLoadError", "Impossibile leggere i loader: ");
        it.put("fabricNoLoaders", "Nessun loader Fabric per questa versione.");
        it.put("fabricNoInstalledGames", "Non ci sono versioni di gioco installate da cui partire.");
        it.put("modAdd", "Aggiungi mod...");
        it.put("modRemove", "Rimuovi");
        it.put("modRefresh", "Aggiorna");
        it.put("modCount", "{enabled}/{total} attive");
        it.put("modRemoveConfirm", "Rimuovere definitivamente le mod selezionate dal disco?");

        en.put("vdOpenButton", "Download versions...");
        en.put("vdTitle", "Download versions");
        en.put("vdFilter", "Search:");
        en.put("vdDownload", "Download selected");
        en.put("vdClose", "Close");
        en.put("vdLoading", "Reading Mojang manifests...");
        en.put("vdLoaded", "%d versions available. Select one or more (double-click = download).");
        en.put("vdLoadError", "Could not read the manifests: ");
        en.put("vdProgress", "Downloading %d/%d: %s");
        en.put("vdDone", "Done: %d downloaded, %d errors.");
        en.put("vdError", "Error downloading %s: %s");
        en.put("browseJava", "Choose Java");
        en.put("resizable", "Resizable window");
        en.put("logResolvingLibraries", "Resolving libraries from the Mojang manifest...");
        en.put("logLibraryResolveError", "ERROR downloading libraries, launch aborted: ");
        en.put("logResolvingAssets", "Checking/downloading assets (textures, sounds...)...");
        en.put("logAssetResolveError", "ERROR downloading assets, launch aborted: ");
        en.put("widthLabel", "Width:");
        en.put("heightLabel", "Height:");
        en.put("play", "Play");
        en.put("chooseJavaDialogTitle", "Select Java executable");
        en.put("logGameDirDetected", "Game folder detected: ");
        en.put("logOsDetected", "Operating system detected: ");
        en.put("logLaunchHeader", "=== LAUNCH ===");
        en.put("logJar", "Jar: ");
        en.put("logEntry", "Entry: ");
        en.put("logDimensions", "Dimensions: ");
        en.put("logResizableSuffix", " (resizable: ");
        en.put("logInvalidDimension", "Invalid dimension value (\"%s\"), using default %d");
        en.put("logRubyDungDetected", "RubyDung class detected in jar (%s): launching directly without applet.");
        en.put("logJarReadError", "Could not read jar \"%s\": %s");
        en.put("logError", "ERROR: ");
        en.put("usernameLabel", "Username:");
        en.put("logInvalidUsername", "Invalid or empty username, using \"Player\".");
        en.put("skinNone", "None (default Steve/Alex)");
        en.put("skinBrowse", "Browse file...");
        en.put("skinCustomLabel", "Custom file: ");
        en.put("chooseSkinDialogTitle", "Choose a skin image (PNG)");
        en.put("skinInvalidFile", "The selected file is not a valid PNG image.");
        en.put("logSkinApplying", "Applying custom skin...");
        en.put("logSkinError", "WARNING: custom skin not applied: ");
        en.put("languageLabel", "Language:");
        en.put("versionLabel", "Version:");
        en.put("skinLabel", "Skin:");
        en.put("javaLabel", "Java:");
        en.put("secGame", "Game");
        en.put("secJava", "Java");
        en.put("secWindow", "Window");
        en.put("segLibraries", "Libraries");
        en.put("segNatives", "Natives");
        en.put("segAssets", "Assets");
        en.put("segGame", "Game launch");
        en.put("progIdle", "Ready");
        en.put("progManifest", "Reading the Mojang manifest...");
        en.put("progLibraries", "Downloading libraries... %d/%d  %s");
        en.put("progNatives", "Downloading natives... %d/%d  %s");
        en.put("progAssets", "Downloading assets (textures, sounds...)...");
        en.put("progGameStarting", "Starting the game...");
        en.put("progGameLoading", "Loading the game... (%d/%d)");
        en.put("progGameReady", "Game started");
        en.put("progGameCrashed", "The game exited with an error (code %d)");
        en.put("progFailed", "Error: launch aborted");
        en.put("autoJava", "Automatic Java (like the official launcher)");
        en.put("autoJavaTooltip", "Downloads and uses the right Java for the selected version (Java 8 for old versions, etc.) instead of the one installed on this PC.");
        en.put("segJava", "Java");
        en.put("progJava", "Downloading Java... %d/%d MB");
        en.put("logJavaRuntime", "This version needs the Java runtime \"%s\" (Java %d).");
        en.put("logJavaUsing", "Using Java: ");
        en.put("logClassTooNew", "WARNING: %s is compiled for Java %d but the game will run on Java %d (UnsupportedClassVersionError). Recompile with Compila.bat (it builds the class for Java 8).");
        en.put("logJavaFallback", "WARNING: automatic Java not available (%s): using the manually chosen Java.");
        en.put("logParentJar", "Adding the parent version jar to the classpath: ");
        en.put("logParentJarMissing", "WARNING: the parent version jar \"%s\" does not exist. Fabric/Forge won't find the game. Download the vanilla version first with \"Download versions...\".");

        en.put("verGroupVanilla", "Vanilla");
        en.put("verGroupFabric", "Fabric");
        en.put("modDimmed", "Mods need a loader\n(Forge, NeoForge, Fabric, Quilt).\nSelect one of those versions.");
        en.put("skinCheckLoaded", "Skin: the game loaded the skin resource pack.");
        en.put("skinCheckMissing", "WARNING: the game did NOT enable the skin resource pack. From the game log:");
        en.put("skinModelClassic", "Model: classic (4 px arms)");
        en.put("skinModelSlim", "Model: slim (3 px arms)");
        en.put("skinDragHint", "Drag the preview with the mouse to rotate it.");
        en.put("profileLabel", "Profile:");
        en.put("profileNew", "New...");
        en.put("profileDelete", "Delete");
        en.put("profileDefaultName", "Default");
        en.put("profileNewTitle", "New profile");
        en.put("profileNameLabel", "Profile name (starts as a copy of the current one):");
        en.put("profileNewName", "New profile");
        en.put("profileDedicated", "Separate game folder (mods and settings only for this profile)");
        en.put("profileConfirmDelete", "Delete profile \"%s\"? Mods and game folders are not deleted.");
        en.put("profileLast", "The last profile cannot be deleted.");
        en.put("memoryLabel", "Memory:");
        en.put("memoryAuto", "Auto");
        en.put("memoryAutoValue", "automatic");
        en.put("memoryTotalRam", "Computer RAM: %d MB");
        en.put("jvmLabel", "JVM arguments:");
        en.put("jvmPresetNone", "No preset");
        en.put("jvmPresetPerf", "Performance (G1GC)");
        en.put("accountOffline", "Offline");
        en.put("accountMicrosoft", "Microsoft");
        en.put("accountNeedLogin", "Sign in to your Microsoft account first from Tools > Microsoft account.");
        en.put("skinLibrary", "Library...");
        en.put("noVersionSelected", "Select a version first.");
        en.put("logMsRefreshing", "Refreshing the Microsoft session...");
        en.put("logMsAs", "Signed in as: ");
        en.put("logMsError", "Microsoft account error: ");
        en.put("menuVersion", "Version");
        en.put("menuRepair", "Repair selected version...");
        en.put("menuRemove", "Remove selected version...");
        en.put("menuOpenGameDir", "Open game folder");
        en.put("menuImportPack", "Import modpack (.mrpack)...");
        en.put("menuContent", "Content");
        en.put("menuModrinth", "Search Modrinth...");
        en.put("menuModUpdates", "Mod updates...");
        en.put("menuPacks", "Resource packs and shaders...");
        en.put("menuTools", "Tools");
        en.put("menuLogs", "Game logs...");
        en.put("menuAccount", "Microsoft account...");
        en.put("menuUpdate", "Check for launcher updates");
        en.put("menuUpdateOnStart", "Check for updates on startup");
        en.put("repairTitle", "Repair");
        en.put("repairRunning", "Checking jar, libraries, natives and assets...");
        en.put("repairDone", "Done: the version has been verified.");
        en.put("repairError", "Error: ");
        en.put("removeConfirm", "Remove version <b>%s</b>?<br>Space freed: %s.<br>Libraries and assets are shared and stay.");
        en.put("removeDependents", "Warning: these versions depend on this one and would stop working:");
        en.put("removeInstanceAlso", "Also delete the instance folder (mods and config, %s). Shared worlds are NOT touched.");
        en.put("importTitle", "Import modpack");
        en.put("importRunning", "Importing...");
        en.put("importDone", "Modpack \"%s\" imported: the new profile is in the list.");
        en.put("importError", "Import error: ");
        en.put("updateNotConfigured", "The GitHub repository is not configured.\nSet GITHUB_REPO in LauncherInfo.java (e.g. \"user/repo\") and recompile.");
        en.put("updateNone", "You are up to date (version %s).");
        en.put("updateAvailable", "<html>New version available: <b>%s</b> (you have %s).</html>");
        en.put("updateInstall", "Download and install");
        en.put("updateLater", "Later");
        en.put("updateDownloading", "Downloading the update...");
        en.put("updateInstalled", "Update installed (%d files). Restart the launcher to use the new version.");
        en.put("updateError", "Update error: ");
        en.put("logViewerTitle", "Game logs");
        en.put("logViewerOnlyProblems", "Problems only");
        en.put("logViewerCopy", "Copy");
        en.put("logViewerNone", "No logs found in this game folder. Launch the game first.");
        en.put("logViewerNoProblems", "No errors or warnings in the log.");
        en.put("mrTitle", "Search Modrinth");
        en.put("mrSearch", "Search");
        en.put("mrInstall", "Install");
        en.put("mrFor", "For Minecraft ");
        en.put("mrType_mod", "Mods");
        en.put("mrType_resourcepack", "Resource packs");
        en.put("mrType_shader", "Shaders");
        en.put("mrNeedLoader", "Mods need a loader: select a Fabric, Forge, NeoForge or Quilt version.");
        en.put("mrSearching", "Searching...");
        en.put("mrNoResults", "No results for this version.");
        en.put("mrError", "Error: ");
        en.put("mrInstalling", "Installing ");
        en.put("mrAlreadyThere", "Already installed.");
        en.put("mrInstalled", "Installed: ");
        en.put("muTitle", "Mod updates");
        en.put("muNew", "New version");
        en.put("muUpdate", "Update selected");
        en.put("muChecking", "Checking installed mods on Modrinth...");
        en.put("muNone", "All recognized mods are up to date.");
        en.put("muFound", "Updates available: %d");
        en.put("muUpdating", "Updating...");
        en.put("muDone", "Updated: %d (old ones are in mods-backup).");
        en.put("ctTitle", "Resource packs and shaders");
        en.put("ctSize", "Size");
        en.put("ctSearchModrinth", "Search Modrinth...");
        en.put("ctNoteResource", "Changes apply from the next game launch. The folder is shared across all instances.");
        en.put("ctNoteShader", "Shaders are then chosen in-game (Iris or OptiFine). The folder is shared across all instances.");
        en.put("ctConfirmRemove", "Delete \"%s\"?");
        en.put("slTitle", "Skin library");
        en.put("slUse", "Use this skin");
        en.put("slAddFile", "Add from file...");
        en.put("slDownload", "Download");
        en.put("slPremiumName", "Download from a premium account name:");
        en.put("slCopySet", "Copy /skin set <name>");
        en.put("slCopyUrl", "Copy /skin url <link>...");
        en.put("slSkinsRestorerHint", "/skin commands only work on servers with SkinsRestorer.");
        en.put("slDownloading", "Downloading...");
        en.put("slDownloaded", "Downloaded: ");
        en.put("slAskUrl", "Direct link to the skin PNG:");
        en.put("slCopied", "Copied: ");
        en.put("acTitle", "Microsoft account");
        en.put("acHelp", "To play online with your account you need the Client ID of a free Azure app:\n1) portal.azure.com > App registrations > New registration\n2) Account types: \"Personal Microsoft accounts only\"\n3) Authentication > \"Allow public client flows\": Yes\n4) Copy the Application (client) ID below.\nNote: Mojang approves new apps manually; until approved, sign-in may answer \"Invalid app registration\".");
        en.put("acClientId", "Client ID:");
        en.put("acStatus", "Status:");
        en.put("acLogin", "Sign in");
        en.put("acLogout", "Sign out");
        en.put("acLoggedAs", "signed in as ");
        en.put("acNotLoggedIn", "not signed in");
        en.put("acBadClientId", "The Client ID must be a UUID (36 characters).");
        en.put("acContacting", "Contacting Microsoft...");
        en.put("acEnterCode", "Enter the code (copied to clipboard) at");
        en.put("acOk", "Signed in.");
        en.put("acError", "Error: ");
        en.put("modFolder", "Mods folder: ");
        en.put("modOpenFolder", "Open folder");
        en.put("verGroupForge", "Forge");
        en.put("verGroupNeoForge", "NeoForge");
        en.put("verGroupQuilt", "Quilt");
        en.put("verGroupOther", "Other");
        en.put("installLoader", "Install loader...");
        en.put("loaderTitle", "Install mod loader");
        en.put("loaderKind", "Mod loader:");
        en.put("loaderGameVersion", "Game version:");
        en.put("loaderVersion", "Loader version:");
        en.put("loaderInstall", "Install");
        en.put("loaderLoading", "Reading available versions...");
        en.put("loaderNone", "No version of this loader for this game version.");
        en.put("loaderLoadError", "Could not read versions: ");
        en.put("loaderInstalling", "Installing (Forge/NeoForge can take a few minutes)...");
        en.put("loaderInstalled", "Installed: ");
        en.put("loaderInstallError", "Install error: ");
        en.put("loaderOptifine", "OptiFine (.jar, optional):");
        en.put("loaderOptifineBrowse", "Browse...");
        en.put("loaderOptifineMismatch", "The file \"%s\" does not look like it is for Minecraft %s. Add it anyway?");
        en.put("loaderOptifineAdded", " + OptiFine added to mods");
        en.put("secMods", "Mods");
        en.put("modColName", "Name");
        en.put("modColVersion", "Version");
        en.put("toggleFavoriteTooltip", "Add/remove the selected version from favorites");
        en.put("installFabric", "Install Fabric...");
        en.put("tabPlay", "Play");
        en.put("tabMods", "Mods");
        en.put("fabricTitle", "Install Fabric");
        en.put("fabricGameVersion", "Game version:");
        en.put("fabricLoaderVersion", "Loader version:");
        en.put("fabricInstall", "Install");
        en.put("fabricInstalling", "Downloading Fabric profile...");
        en.put("fabricInstalled", "Installed: ");
        en.put("fabricInstallError", "Install error: ");
        en.put("fabricLoadingLoaders", "Reading available Fabric loaders...");
        en.put("fabricLoadError", "Could not read loaders: ");
        en.put("fabricNoLoaders", "No Fabric loader for this version.");
        en.put("fabricNoInstalledGames", "No game versions installed to start from.");
        en.put("modAdd", "Add mod...");
        en.put("modRemove", "Remove");
        en.put("modRefresh", "Refresh");
        en.put("modCount", "{enabled}/{total} enabled");
        en.put("modRemoveConfirm", "Permanently remove the selected mods from disk?");
    }

    private String t(String key) {
        Map<String, String> dict = "en".equals(lang) ? en : it;
        return dict.getOrDefault(key, key);
    }

    private void applyLanguage() {
        browseJavaButton.setText(t("browseJava"));
        downloadVersionsButton.setText(t("vdOpenButton"));
        installLoaderButton.setText(t("installLoader"));
        toggleFavoriteButton.setToolTipText(t("toggleFavoriteTooltip"));
        autoJavaBox.setText(t("autoJava"));
        autoJavaBox.setToolTipText(t("autoJavaTooltip"));
        resizableBox.setText(t("resizable"));
        widthLabel.setText(t("widthLabel"));
        heightLabel.setText(t("heightLabel"));
        playButton.setText(t("play"));
        usernameLabel.setText(t("usernameLabel"));
        browseSkinButton.setText(t("skinBrowse"));
        languageLabel.setText(t("languageLabel"));
        versionLabel.setText(t("versionLabel"));
        skinLabel.setText(t("skinLabel"));
        profileLabel.setText(t("profileLabel"));
        newProfileButton.setText(t("profileNew"));
        deleteProfileButton.setText(t("profileDelete"));
        skinLibraryButton.setText(t("skinLibrary"));
        memoryLabel.setText(t("memoryLabel"));
        jvmLabel.setText(t("jvmLabel"));
        autoMemoryBox.setText(t("memoryAuto"));
        updateMemoryUi();
        jvmPresetBox.repaint();
        accountBox.repaint();
        applyMenuLanguage();
        if (skinViewer != null) refreshSkinInfoText(getSelectedSkinFile() != null);
        javaLabel.setText(t("javaLabel"));
        setSectionTitle(gameSection, t("secGame"));
        setSectionTitle(javaSection, t("secJava"));
        setSectionTitle(windowSection, t("secWindow"));
        progressBar.setLabels(t("segLibraries"), t("segNatives"), t("segJava"), t("segAssets"), t("segGame"));
        progressBar.setIdleText(t("progIdle"));

        if (modPanel != null) {
            setSectionTitle(modPanel, t("secMods"));
            modPanel.applyLanguage();
            updateModDim();
        }

        sortModeBox.repaint();
        reloadSkinBoxLabels();
    }

    private boolean isWindows() {
        return System.getProperty("os.name").toLowerCase().contains("win");
    }

    private String resolveGameDir() {
        try {
            File source = new File(
                    MinecraftCMDLauncherGUI.class.getProtectionDomain()
                            .getCodeSource().getLocation().toURI()
            );
            if (source.isFile()) {
                source = source.getParentFile();
            }
            return source.getAbsolutePath();
        } catch (URISyntaxException | NullPointerException e) {
            return System.getProperty("user.dir");
        }
    }

    private String guessJavaPath() {
        String execName = isWindows() ? "java.exe" : "java";
        File bundled = new File(gameDir + File.separator + ".java" + File.separator + "bin" + File.separator + execName);

        if (bundled.isFile()) {
            return bundled.getAbsolutePath();
        }

        if (isWindows()) {
            File defaultJdk = new File(DEFAULT_WINDOWS_JAVA_PATH);
            if (defaultJdk.isFile()) {
                return defaultJdk.getAbsolutePath();
            }
        }

        return "java";
    }

    private void openVersionDownloader() {
        new VersionDownloadDialog(this, gameDir, this::t, "en".equals(lang), this::log,
                this::refreshVersions).setVisible(true);
    }

    private void refreshVersions() {
        prefs.invalidateReleaseTimes();
        reloadVersionBox((String) versionBox.getSelectedItem());
    }

    private void chooseJava() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(t("chooseJavaDialogTitle"));
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            javaPathField.setText(chooser.getSelectedFile().getAbsolutePath());
        }
    }

    // ================= SKIN =================

    private static final class SkinItem {
        final String id;
        final String label;

        SkinItem(String id, String label) {
            this.id = id;
            this.label = label;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    private void loadSkinBoxItems() {
        skinBox.removeAllItems();
        skinBox.addItem(new SkinItem(SKIN_NONE, t("skinNone")));

        File[] presetFiles = presetsDir.listFiles((d, name) -> name.toLowerCase().endsWith(".png"));
        if (presetFiles != null) {
            Arrays.sort(presetFiles, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
            for (File f : presetFiles) {
                skinBox.addItem(new SkinItem(f.getAbsolutePath(), f.getName()));
            }
        }

        if (customSkinPath != null) {
            String name = new File(customSkinPath).getName();
            skinBox.addItem(new SkinItem(customSkinPath, t("skinCustomLabel") + name));
        }
    }

    private void reloadSkinBoxLabels() {
        if (skinBox == null) return;
        String selectedId = getSelectedSkinId();
        loadSkinBoxItems();
        selectSkinById(selectedId);
    }

    private String getSelectedSkinId() {
        SkinItem item = (SkinItem) skinBox.getSelectedItem();
        return item == null ? SKIN_NONE : item.id;
    }

    private void selectSkinById(String id) {
        if (id == null) {
            skinBox.setSelectedIndex(0);
            return;
        }
        for (int i = 0; i < skinBox.getItemCount(); i++) {
            if (id.equals(skinBox.getItemAt(i).id)) {
                skinBox.setSelectedIndex(i);
                return;
            }
        }
        skinBox.setSelectedIndex(0);
    }

    private void chooseCustomSkin() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(t("chooseSkinDialogTitle"));
        chooser.setFileFilter(new FileNameExtensionFilter("PNG", "png"));

        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) {
            return;
        }

        File chosen = chooser.getSelectedFile();
        try {
            if (javax.imageio.ImageIO.read(chosen) == null) {
                JOptionPane.showMessageDialog(this, t("skinInvalidFile"));
                return;
            }
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, t("skinInvalidFile"));
            return;
        }

        customSkinPath = chosen.getAbsolutePath();
        loadSkinBoxItems();
        selectSkinById(customSkinPath);
        updateSkinPreview();
    }

    private void updateSkinPreview() {
        if (skinViewer == null) return;
        File skinFile = getSelectedSkinFile();
        skinViewer.setSkin(skinFile);
        refreshSkinInfoText(skinFile != null);
    }

    private void refreshSkinInfoText(boolean hasSkin) {
        if (skinModelLabel == null) return;
        skinModelLabel.setText(hasSkin ? t(skinViewer.isSlimModel() ? "skinModelSlim" : "skinModelClassic") : " ");
        skinHintLabel.setText(hasSkin ? t("skinDragHint") : " ");
    }

    private File getSelectedSkinFile() {
        String id = getSelectedSkinId();
        if (SKIN_NONE.equals(id)) {
            return null;
        }
        File f = new File(id);
        return f.isFile() ? f : null;
    }

    private String sanitizeUsername(String raw) {
        String trimmed = raw == null ? "" : raw.trim();
        if (trimmed.matches("[A-Za-z0-9_]{1,16}")) {
            return trimmed;
        }
        log(t("logInvalidUsername"));
        return "Player";
    }

    // ================= PREFERENZE =================

    private void loadPrefs() {
        String savedUsername = prefs.get("username", null);
        if (savedUsername != null && !savedUsername.isEmpty()) {
            usernameField.setText(savedUsername);
        }

        autoJavaBox.setSelected(!"false".equals(prefs.get("autoJava", "true")));
        updateJavaFieldsEnabled();

        String savedSkin = prefs.get("skin", null);
        if (savedSkin != null && !savedSkin.isEmpty() && !SKIN_NONE.equals(savedSkin)) {
            File f = new File(savedSkin);
            if (f.isFile() && !isInsidePresetsDir(f)) {
                customSkinPath = savedSkin;
                loadSkinBoxItems();
            }
            selectSkinById(savedSkin);
        }

        reloadVersionBox(null);

        updateSkinPreview();
    }

    private boolean isInsidePresetsDir(File f) {
        try {
            return f.getCanonicalPath().startsWith(presetsDir.getCanonicalPath() + File.separator);
        } catch (IOException e) {
            return false;
        }
    }

    private void savePrefs(String username, String skinId) {
        prefs.set("username", username);
        prefs.set("skin", skinId == null ? SKIN_NONE : skinId);
        prefs.set("autoJava", String.valueOf(autoJavaBox.isSelected()));
    }

    private void log(String msg) {
        if (SwingUtilities.isEventDispatchThread()) {
            logArea.append(msg + "\n");
        } else {
            SwingUtilities.invokeLater(() -> logArea.append(msg + "\n"));
        }
    }

    private int parseDimension(JTextField field, int fallback) {
        try {
            int value = Integer.parseInt(field.getText().trim());
            return value > 0 ? value : fallback;
        } catch (NumberFormatException e) {
            log(String.format(t("logInvalidDimension"), field.getText(), fallback));
            return fallback;
        }
    }


    // ================= PROFILI =================

    private void initProfiles() {
        applyingProfile = true;
        try {
            if (profileStore.isEmpty()) {
                LauncherProfile p = new LauncherProfile();
                p.name = t("profileDefaultName");
                saveUiToProfile(p);          // parte dalle preferenze appena caricate
                p.memoryMb = 0;
                profileStore.add(p);
                profileStore.select(p);
                profileStore.save();
            }
            currentProfile = profileStore.selected();
            refreshProfileBox();
            applyProfileToUi(currentProfile);
        } finally {
            applyingProfile = false;
        }
    }

    private void refreshProfileBox() {
        boolean was = applyingProfile;
        applyingProfile = true;
        try {
            profileBox.removeAllItems();
            for (LauncherProfile p : profileStore.list()) profileBox.addItem(p);
            profileBox.setSelectedItem(currentProfile);
        } finally {
            applyingProfile = was;
        }
    }

    private void saveUiToProfile(LauncherProfile p) {
        String ver = (String) versionBox.getSelectedItem();
        if (ver != null && !isHeader(ver)) p.version = ver;
        p.username = usernameField.getText().trim();
        p.skin = getSelectedSkinId();
        p.autoJava = autoJavaBox.isSelected();
        p.javaPath = javaPathField.getText();
        p.width = parseDimension(widthField, 854);
        p.height = parseDimension(heightField, 480);
        p.resizable = resizableBox.isSelected();
        p.memoryMb = autoMemoryBox.isSelected() ? 0 : currentMemoryMb();
        p.jvmArgs = jvmArgsField.getText();
        p.account = currentAccountMode();
    }

    private void applyProfileToUi(LauncherProfile p) {
        boolean was = applyingProfile;
        applyingProfile = true;
        try {
            if (!"microsoft".equals(p.account) && !p.username.isEmpty()) usernameField.setText(p.username);
            autoJavaBox.setSelected(p.autoJava);
            if (!p.javaPath.isEmpty()) javaPathField.setText(p.javaPath);
            updateJavaFieldsEnabled();
            widthField.setText(String.valueOf(p.width));
            heightField.setText(String.valueOf(p.height));
            resizableBox.setSelected(p.resizable);

            autoMemoryBox.setSelected(p.memoryMb <= 0);
            if (p.memoryMb > 0) memorySlider.setValue(Math.max(memorySlider.getMinimum(), Math.min(memorySlider.getMaximum(), p.memoryMb)));
            updateMemoryUi();
            jvmArgsField.setText(p.jvmArgs);
            jvmPresetBox.setSelectedItem(p.jvmArgs.trim().equals(JvmSettings.PRESET_PERFORMANCE) ? "perf" : "none");
            accountBox.setSelectedItem("microsoft".equals(p.account) ? "microsoft" : "offline");

            if (p.skin != null && !p.skin.isEmpty() && !SKIN_NONE.equals(p.skin)) {
                File f = new File(p.skin);
                if (f.isFile() && !isInsidePresetsDir(f)) {
                    customSkinPath = p.skin;
                    loadSkinBoxItems();
                }
                selectSkinById(p.skin);
            } else {
                selectSkinById(null);
            }
            if (!p.version.isEmpty()) reloadVersionBox(p.version);
            updateSkinPreview();
            syncModsDir();
            updateAccountUi();
        } finally {
            applyingProfile = was;
        }
    }

    private void onProfileSelected() {
        if (applyingProfile) return;
        LauncherProfile sel = (LauncherProfile) profileBox.getSelectedItem();
        if (sel == null || sel == currentProfile) return;
        if (currentProfile != null) saveUiToProfile(currentProfile);
        currentProfile = sel;
        profileStore.select(sel);
        applyProfileToUi(sel);
        profileStore.save();
    }

    private void newProfile() {
        JTextField name = new JTextField(profileStore.uniqueName(t("profileNewName")), 22);
        JCheckBox dedicated = new JCheckBox(t("profileDedicated"), true);
        JPanel panel = new JPanel(new GridLayout(0, 1, 0, 6));
        panel.add(new JLabel(t("profileNameLabel")));
        panel.add(name);
        panel.add(dedicated);
        if (JOptionPane.showConfirmDialog(this, panel, t("profileNewTitle"), JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.PLAIN_MESSAGE) != JOptionPane.OK_OPTION) return;
        String n = name.getText().trim();
        if (n.isEmpty()) return;
        n = profileStore.uniqueName(n);

        if (currentProfile != null) saveUiToProfile(currentProfile);
        LauncherProfile p = (currentProfile != null ? currentProfile : new LauncherProfile()).copy(n);
        p.instance = dedicated.isSelected() ? SafeFiles.safeName(n) : "";
        profileStore.add(p);
        profileStore.select(p);
        currentProfile = p;
        refreshProfileBox();
        applyProfileToUi(p);
        profileStore.save();
    }

    private void deleteProfile() {
        if (currentProfile == null) return;
        if (profileStore.list().size() <= 1) {
            JOptionPane.showMessageDialog(this, t("profileLast"));
            return;
        }
        if (JOptionPane.showConfirmDialog(this, String.format(t("profileConfirmDelete"), currentProfile.name),
                t("profileDelete"), JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
        profileStore.remove(currentProfile);
        currentProfile = profileStore.selected();
        refreshProfileBox();
        applyProfileToUi(currentProfile);
        profileStore.save();
    }

    /** Cartella di gioco della versione: quella dedicata del profilo, altrimenti quella del loader. */
    private File resolveGameDirFor(String versionIdOrJar) {
        if (currentProfile != null && currentProfile.instance != null && !currentProfile.instance.trim().isEmpty()) {
            return new File(new File(gameDir, "instances"), SafeFiles.safeName(currentProfile.instance));
        }
        return ModLoaderKind.gameDirFor(gameDir, versionIdOrJar);
    }

    // ================= MEMORIA / ACCOUNT =================

    private int currentMemoryMb() {
        return Math.max(JvmSettings.MIN_MB,
                Math.round(memorySlider.getValue() / (float) JvmSettings.STEP_MB) * JvmSettings.STEP_MB);
    }

    private void updateMemoryUi() {
        if (autoMemoryBox == null) return;
        boolean auto = autoMemoryBox.isSelected();
        memorySlider.setEnabled(!auto);
        memoryValueLabel.setText(auto ? t("memoryAutoValue") : currentMemoryMb() + " MB");
        long total = JvmSettings.totalRamMb();
        memorySlider.setToolTipText(total > 0 ? String.format(t("memoryTotalRam"), total) : null);
    }

    private String currentAccountMode() {
        Object o = accountBox == null ? null : accountBox.getSelectedItem();
        return "microsoft".equals(o) ? "microsoft" : "offline";
    }

    private String accountDisplay(String mode) {
        if ("microsoft".equals(mode)) {
            return accountStore != null && accountStore.isLoggedIn()
                    ? t("accountMicrosoft") + ": " + accountStore.name : t("accountMicrosoft");
        }
        return t("accountOffline");
    }

    private void onAccountModeChanged() {
        if (applyingProfile) return;
        if ("microsoft".equals(currentAccountMode()) && !accountStore.isLoggedIn()) {
            openAccount();
            if (!accountStore.isLoggedIn()) {
                applyingProfile = true;
                try {
                    accountBox.setSelectedItem("offline");
                } finally {
                    applyingProfile = false;
                }
            }
        }
        updateAccountUi();
    }

    private void updateAccountUi() {
        if (accountBox == null) return;
        boolean ms = "microsoft".equals(currentAccountMode()) && accountStore.isLoggedIn();
        if (ms) usernameField.setText(accountStore.name);
        usernameField.setEnabled(!ms);
        accountBox.repaint();
    }

    // ================= MENU E AZIONI =================

    private JMenuBar buildMenuBar() {
        JMenuBar bar = new JMenuBar();
        menuVersion = new JMenu();
        miRepair = new JMenuItem();
        miRepair.addActionListener(e -> openRepair());
        miRemove = new JMenuItem();
        miRemove.addActionListener(e -> openRemove());
        miOpenDir = new JMenuItem();
        miOpenDir.addActionListener(e -> openGameFolder());
        miImport = new JMenuItem();
        miImport.addActionListener(e -> importMrpack());
        menuVersion.add(miRepair);
        menuVersion.add(miRemove);
        menuVersion.add(miOpenDir);
        menuVersion.addSeparator();
        menuVersion.add(miImport);

        menuContent = new JMenu();
        miModrinth = new JMenuItem();
        miModrinth.addActionListener(e -> openModrinth());
        miModUpdates = new JMenuItem();
        miModUpdates.addActionListener(e -> openModUpdates());
        miPacks = new JMenuItem();
        miPacks.addActionListener(e -> openPacks());
        menuContent.add(miModrinth);
        menuContent.add(miModUpdates);
        menuContent.addSeparator();
        menuContent.add(miPacks);

        menuTools = new JMenu();
        miLogs = new JMenuItem();
        miLogs.addActionListener(e -> openLogs());
        miAccount = new JMenuItem();
        miAccount.addActionListener(e -> openAccount());
        miUpdate = new JMenuItem();
        miUpdate.addActionListener(e -> checkLauncherUpdate(false));
        miUpdateOnStart = new JCheckBoxMenuItem();
        miUpdateOnStart.setSelected(!"false".equals(prefs.get("updateCheck", "true")));
        miUpdateOnStart.addActionListener(e -> {
            prefs.set("updateCheck", String.valueOf(miUpdateOnStart.isSelected()));
            prefs.save();
        });
        menuTools.add(miLogs);
        menuTools.add(miAccount);
        menuTools.addSeparator();
        menuTools.add(miUpdate);
        menuTools.add(miUpdateOnStart);

        bar.add(menuVersion);
        bar.add(menuContent);
        bar.add(menuTools);
        return bar;
    }

    private void applyMenuLanguage() {
        if (menuVersion == null) return;
        menuVersion.setText(t("menuVersion"));
        miRepair.setText(t("menuRepair"));
        miRemove.setText(t("menuRemove"));
        miOpenDir.setText(t("menuOpenGameDir"));
        miImport.setText(t("menuImportPack"));
        menuContent.setText(t("menuContent"));
        miModrinth.setText(t("menuModrinth"));
        miModUpdates.setText(t("menuModUpdates"));
        miPacks.setText(t("menuPacks"));
        menuTools.setText(t("menuTools"));
        miLogs.setText(t("menuLogs"));
        miAccount.setText(t("menuAccount"));
        miUpdate.setText(t("menuUpdate"));
        miUpdateOnStart.setText(t("menuUpdateOnStart"));
    }

    private String selectedVersionJar() {
        String v = (String) versionBox.getSelectedItem();
        return v == null || isHeader(v) ? null : v;
    }

    /** Versione di Minecraft "vera" di un profilo (per i loader e' quella del parent). */
    private String mcVersionOf(String jar) {
        String parent = readInheritsFrom(new File(gameDir + File.separator + "versions" + File.separator + jar));
        return parent != null ? parent : jar.replaceFirst("(?i)\\.jar$", "");
    }

    private boolean newStyleResourcePackIds(String mcId) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^1\\.(\\d+)").matcher(mcId);
        return !m.find() || Integer.parseInt(m.group(1)) >= 13;
    }

    private boolean needVersion() {
        if (selectedVersionJar() != null) return true;
        JOptionPane.showMessageDialog(this, t("noVersionSelected"));
        return false;
    }

    private void openGameFolder() {
        String jar = selectedVersionJar();
        File dir = jar != null ? resolveGameDirFor(jar) : new File(gameDir);
        dir.mkdirs();
        try {
            Desktop.getDesktop().open(dir);
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, dir.getPath());
        }
    }

    private void openRepair() {
        if (!needVersion()) return;
        final String id = selectedVersionJar().replaceFirst("(?i)\\.jar$", "");
        ProgressDialog.run(this, t("repairTitle") + " " + id, t("vdClose"), t("repairError"), d -> {
            d.status(t("repairRunning"));
            List<String> report = new VersionTools(gameDir, d::log).repair(id,
                    (done, total, label) -> d.progress(done, total),
                    (done, total, label) -> d.progress(done, total));
            for (String line : report) d.log(line);
            return t("repairDone");
        });
    }

    private void openRemove() {
        if (!needVersion()) return;
        final String id = selectedVersionJar().replaceFirst("(?i)\\.jar$", "");
        VersionTools tools = new VersionTools(gameDir, this::log);
        VersionTools.Plan plan = tools.planRemove(id);

        File instance = ModLoaderKind.detect(id).sharesGameDir() ? null : ModLoaderKind.instanceDir(gameDir, id);
        boolean hasInstance = instance != null && instance.isDirectory();

        StringBuilder msg = new StringBuilder("<html>" + String.format(t("removeConfirm"), id, SafeFiles.human(plan.bytes)));
        if (!plan.dependents.isEmpty()) {
            msg.append("<br><br><font color='#B00020'>").append(t("removeDependents")).append("<br>")
                    .append(String.join(", ", plan.dependents)).append("</font>");
        }
        msg.append("</html>");
        JPanel panel = new JPanel(new GridLayout(0, 1, 0, 8));
        panel.add(new JLabel(msg.toString()));
        JCheckBox alsoInstance = null;
        if (hasInstance) {
            alsoInstance = new JCheckBox(String.format(t("removeInstanceAlso"), SafeFiles.human(SafeFiles.size(instance.toPath()))));
            panel.add(alsoInstance);
        }
        if (JOptionPane.showConfirmDialog(this, panel, t("menuRemove"), JOptionPane.OK_CANCEL_OPTION,
                JOptionPane.WARNING_MESSAGE) != JOptionPane.OK_OPTION) return;
        try {
            tools.remove(id);
            if (alsoInstance != null && alsoInstance.isSelected()) {
                SafeFiles.deleteRecursive(instance.toPath());   // i mondi condivisi NON vengono toccati
                log("Rimossa istanza: " + instance.getPath());
            }
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, e.getMessage());
        }
        reloadVersionBox(null);
    }

    private void importMrpack() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle(t("importTitle"));
        chooser.setFileFilter(new FileNameExtensionFilter("Modrinth modpack (.mrpack)", "mrpack"));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        final File file = chooser.getSelectedFile();
        final MrPackImporter.Result[] result = new MrPackImporter.Result[1];

        ProgressDialog.run(this, t("importTitle"), t("vdClose"), t("importError"), d -> {
            d.status(t("importRunning"));
            MrPackImporter importer = new MrPackImporter(gameDir, d::log, loaderInstaller, this::javaForInstaller);
            result[0] = importer.importPack(file, (done, total) -> d.progress(done, total));
            return String.format(t("importDone"), result[0].profileName);
        });

        MrPackImporter.Result r = result[0];
        if (r == null) return;
        if (currentProfile != null) saveUiToProfile(currentProfile);
        LauncherProfile p = (currentProfile != null ? currentProfile : new LauncherProfile())
                .copy(profileStore.uniqueName(r.profileName));
        p.version = r.versionJar;
        p.instance = r.instanceName;
        profileStore.add(p);
        profileStore.select(p);
        currentProfile = p;
        refreshProfileBox();
        applyProfileToUi(p);
        profileStore.save();
    }

    private void openModrinth() {
        if (!needVersion()) return;
        String jar = selectedVersionJar();
        new ModrinthDialog(this, ModLoaderKind.detect(jar), mcVersionOf(jar), resolveGameDirFor(jar),
                this::t, () -> modPanel.refresh());
    }

    private void openModUpdates() {
        if (!needVersion()) return;
        String jar = selectedVersionJar();
        new ModUpdatesDialog(this, ModLoaderKind.detect(jar), mcVersionOf(jar), resolveGameDirFor(jar),
                this::t, () -> modPanel.refresh());
    }

    private void openPacks() {
        if (!needVersion()) return;
        String jar = selectedVersionJar();
        String mc = mcVersionOf(jar);
        new ContentDialog(this, resolveGameDirFor(jar), newStyleResourcePackIds(mc), ModLoaderKind.detect(jar), mc,
                this::t, () -> modPanel.refresh());
    }

    private void openLogs() {
        String jar = selectedVersionJar();
        new GameLogDialog(this, jar != null ? resolveGameDirFor(jar) : new File(gameDir), this::t);
    }

    private void openAccount() {
        new AccountDialog(this, accountStore, this::t, this::updateAccountUi);
        updateAccountUi();
    }

    private void openSkinLibrary() {
        presetsDir.mkdirs();
        new SkinLibraryDialog(this, presetsDir, getSelectedSkinId(), this::t,
                f -> {
                    loadSkinBoxItems();
                    selectSkinById(f.getAbsolutePath());
                    if (!f.getAbsolutePath().equals(getSelectedSkinId())) {
                        customSkinPath = f.getAbsolutePath();
                        loadSkinBoxItems();
                        selectSkinById(f.getAbsolutePath());
                    }
                    updateSkinPreview();
                },
                () -> {
                    String keep = getSelectedSkinId();
                    loadSkinBoxItems();
                    selectSkinById(keep);
                    updateSkinPreview();
                });
    }

    // ================= AGGIORNAMENTO DEL LAUNCHER =================

    private void checkLauncherUpdate(boolean silent) {
        if (LauncherInfo.GITHUB_REPO.isEmpty()) {
            if (!silent) JOptionPane.showMessageDialog(this, t("updateNotConfigured"));
            return;
        }
        new Thread(() -> {
            try {
                UpdateChecker.Release r = new UpdateChecker().latest(LauncherInfo.GITHUB_REPO);
                if (r == null || !UpdateChecker.isNewer(r.tag, LauncherInfo.VERSION)) {
                    if (!silent) SwingUtilities.invokeLater(() ->
                            JOptionPane.showMessageDialog(this, String.format(t("updateNone"), LauncherInfo.VERSION)));
                    return;
                }
                SwingUtilities.invokeLater(() -> offerUpdate(r));
            } catch (Exception e) {
                if (!silent) SwingUtilities.invokeLater(() ->
                        JOptionPane.showMessageDialog(this, t("updateError") + e.getMessage()));
            }
        }, "update-check").start();
    }

    private void offerUpdate(UpdateChecker.Release r) {
        JTextArea notes = new JTextArea(r.notes == null ? "" : r.notes, 10, 48);
        notes.setEditable(false);
        notes.setLineWrap(true);
        notes.setWrapStyleWord(true);
        JPanel panel = new JPanel(new BorderLayout(0, 8));
        panel.add(new JLabel(String.format(t("updateAvailable"), r.tag, LauncherInfo.VERSION)), BorderLayout.NORTH);
        panel.add(new JScrollPane(notes), BorderLayout.CENTER);

        boolean canInstall = r.assetUrl != null;
        Object[] options = canInstall ? new Object[]{t("updateInstall"), t("updateLater")} : new Object[]{t("updateLater")};
        int choice = JOptionPane.showOptionDialog(this, panel, t("menuUpdate"), JOptionPane.DEFAULT_OPTION,
                JOptionPane.INFORMATION_MESSAGE, null, options, options[0]);
        if (!canInstall || choice != 0) return;

        ProgressDialog.run(this, t("menuUpdate"), t("vdClose"), t("updateError"), d -> {
            d.status(t("updateDownloading"));
            int n = new UpdateChecker().install(r, new File(gameDir), (done, total) -> d.progress(done, total));
            return String.format(t("updateInstalled"), n);
        });
    }

    private void launch() {
        String javaPath = javaPathField.getText();
        String jar = (String) versionBox.getSelectedItem();
        if (jar == null || isHeader(jar)) {
            JOptionPane.showMessageDialog(this, t("noVersionSelected"));
            return;
        }
        boolean autoJava = autoJavaBox.isSelected();
        boolean resizable = resizableBox.isSelected();
        int width = parseDimension(widthField, 854);
        int height = parseDimension(heightField, 480);

        boolean microsoft = "microsoft".equals(currentAccountMode());
        if (microsoft && !accountStore.isLoggedIn()) {
            JOptionPane.showMessageDialog(this, t("accountNeedLogin"));
            return;
        }
        String username = microsoft ? accountStore.name : sanitizeUsername(usernameField.getText());
        File skinFile = getSelectedSkinFile();

        savePrefs(username, getSelectedSkinId());
        if (currentProfile != null) {
            saveUiToProfile(currentProfile);
            profileStore.save();
        }

        LaunchExtras extras = new LaunchExtras();
        extras.jvmArgs = JvmSettings.buildArgs(autoMemoryBox.isSelected() ? 0 : currentMemoryMb(), jvmArgsField.getText());
        extras.microsoft = microsoft;
        extras.gameDir = resolveGameDirFor(jar);
        launchExtras = extras;

        modPanel.refresh();

        playButton.setEnabled(false);
        progressBar.reset();

        new Thread(() -> {
            try {
                doLaunch(javaPath, jar, autoJava, resizable, width, height, username, skinFile);
            } finally {
                SwingUtilities.invokeLater(() -> playButton.setEnabled(true));
            }
        }, "launch-thread").start();
    }

    private void doLaunch(String javaPath, String jar, boolean autoJava, boolean resizable,
                           int width, int height, String username, File skinFile) {

        List<String> cmd = new ArrayList<>();

        cmd.add(javaPath);
        cmd.addAll(launchExtras.jvmArgs);      // -Xmx/-Xms e argomenti liberi del profilo

        String versionName = jar.replaceFirst("(?i)\\.jar$", "");
        File jarFile = new File(gameDir + File.separator + "versions" + File.separator + jar);

        // Account Microsoft: sessione nuova dal refresh token salvato (i token Minecraft durano ~24 ore)
        MicrosoftAuth.Session msSession = null;
        if (launchExtras.microsoft) {
            log(t("logMsRefreshing"));
            try {
                msSession = new MicrosoftAuth(accountStore.clientId).refresh(accountStore.refreshToken);
                accountStore.setSession(msSession);
                accountStore.save();
                log(t("logMsAs") + msSession.name);
            } catch (Exception e) {
                log(t("logMsError") + e.getMessage());
                progressBar.fail(t("progFailed"));
                return;
            }
        }
        launchSession = msSession;
        final String playerName = msSession != null ? msSession.name : username;

        log(t("logResolvingLibraries"));
        progressBar.setIndeterminate(SEG_LIBS, t("progManifest"));

        LibraryManager.Result libResult;
        try {
            LibraryManager libraryManager = new LibraryManager(gameDir, this::log);
            libResult = libraryManager.resolve(versionName,
                    (done, total, label) -> progressBar.setProgress(SEG_LIBS, done, total,
                            String.format(t("progLibraries"), done, total, label)),
                    (done, total, label) -> progressBar.setProgress(SEG_NATIVES, done, total,
                            String.format(t("progNatives"), done, total, label)));
        } catch (Exception e) {
            log(t("logLibraryResolveError") + e.getMessage());
            progressBar.fail(t("progFailed"));
            return;
        }

        if (autoJava) {
            progressBar.setIndeterminate(SEG_JAVA, t("progJava").replace("%d/%d", "..."));
            log(String.format(t("logJavaRuntime"), libResult.javaComponent, libResult.javaMajorVersion));
            try {
                JavaRuntimeManager runtimeManager = new JavaRuntimeManager(gameDir, this::log);
                File runtimeJava = runtimeManager.resolve(libResult.javaComponent,
                        (done, total, label) -> progressBar.setProgress(SEG_JAVA, done, total,
                                String.format(t("progJava"), done / 1024, total / 1024)));
                cmd.set(0, runtimeJava.getAbsolutePath());
                log(t("logJavaUsing") + cmd.get(0));
            } catch (Exception e) {
                log(String.format(t("logJavaFallback"), e.getMessage()));
                progressBar.complete(SEG_JAVA, "");
            }
        } else {
            progressBar.complete(SEG_JAVA, "");
        }

        log(t("logResolvingAssets"));
        progressBar.setIndeterminate(SEG_ASSETS, t("progAssets"));

        AssetManager.Result assetsResult;
        try {
            AssetManager assetManager = new AssetManager(gameDir, this::log);
            assetsResult = assetManager.resolve(versionName);
        } catch (Exception e) {
            log(t("logAssetResolveError") + e.getMessage());
            progressBar.fail(t("progFailed"));
            return;
        }
        progressBar.complete(SEG_ASSETS, null);

        // Cartella di gioco di questa versione: radice per vanilla/Fabric, istanza per gli altri loader.
        // Le istanze condividono mondi/resource pack/shader/screenshot con la radice (vedi InstanceLinks).
        ModLoaderKind launchKind = ModLoaderKind.detect(versionName);
        File versionGameDir = launchExtras.gameDir;
        versionGameDir.mkdirs();
        if (!versionGameDir.getAbsoluteFile().equals(new File(gameDir).getAbsoluteFile())) {
            InstanceLinks.prepare(new File(gameDir), versionGameDir, this::log);
        }
        if (launchKind != ModLoaderKind.VANILLA) logModProblems(launchKind, versionGameDir);

        File legacySkinOverrideDir = null;
        // con un account Microsoft la skin e' quella vera dell'account: il pack del launcher va tolto
        if (launchSession != null) skinFile = null;
        String skinMcId = readInheritsFrom(jarFile) != null ? readInheritsFrom(jarFile) : versionName;
        try {
            SkinManager skinManager = new SkinManager(gameDir, this::log);
            if (SkinManager.usesResourcePack(skinMcId)) {
                // Versioni moderne: la skin e' un resource pack (le texture di default stanno nel jar,
                // non negli asset). Con "nessuna skin" il pack viene tolto.
                if (skinFile != null) log(t("logSkinApplying"));
                skinManager.syncResourcePack(skinFile, versionGameDir, skinMcId,
                        new File(gameDir + File.separator + "versions" + File.separator + skinMcId + ".jar"));
                if (skinFile != null) startSkinPackCheck(versionGameDir);
            } else if (skinFile != null) {
                log(t("logSkinApplying"));
                skinManager.applyToAssets(skinFile, assetsResult);
                legacySkinOverrideDir = skinManager.prepareLegacyOverrideDir(skinFile, versionName, jarFile);
            }
        } catch (Exception e) {
            log(t("logSkinError") + e.getMessage());
        }

        // ================= LOADER CON PROPRIO PROFILO (Forge, NeoForge, Quilt, ...) =================
        // Fabric e il vanilla restano sul percorso storico (MinecraftAppletWrapper). Tutti gli
        // altri loader hanno mainClass e argomenti propri nel version json: si avviano da li'.
        String profileMain = MinimalJson.asString(libResult.versionJson.get("mainClass"));
        String profileParent = readInheritsFrom(jarFile);
        if (usesProfileLaunch(profileMain, profileParent)) {
            launchFromProfile(cmd, jar, versionName, profileParent, libResult, assetsResult,
                    width, height, playerName);
            return;
        }

        cmd.add("-Djava.library.path=" + libResult.nativesDir.getAbsolutePath());
        cmd.add("-Dorg.lwjgl.librarypath=" + libResult.nativesDir.getAbsolutePath());
        cmd.add("-Dsun.arch.data.model=32");
        cmd.add("-Djava.awt.headless=false");
        cmd.add("-Dmc.width=" + width);
        cmd.add("-Dmc.height=" + height);
        cmd.add("-Dmc.resizable=" + resizable);
        cmd.add("-Dmc.versionName=" + versionName);
        cmd.add("-Dmc.assetsDir=" + assetsResult.assetsDir.getAbsolutePath());
        cmd.add("-Dmc.assetIndex=" + assetsResult.assetIndexId);
        cmd.add("-Dmc.username=" + playerName);
        if (launchSession != null) {
            cmd.add("-Dmc.uuid=" + launchSession.uuid);
            cmd.add("-Dmc.accessToken=" + launchSession.accessToken);
            cmd.add("-Dmc.userType=msa");
        }

        if (needsLegacyOpenglFlags(jarFile)) {
            cmd.add("-Dorg.lwjgl.opengl.Display.allowSoftwareOpenGL=true");
            cmd.add("-Dorg.lwjgl.opengl.Display.useLegacyContext=true");
            cmd.add("-Dsun.java2d.opengl=false");
        }

        cmd.add("-cp");

        StringBuilder cpBuilder = new StringBuilder();

        if (legacySkinOverrideDir != null) {
            cpBuilder.append(legacySkinOverrideDir.getAbsolutePath()).append(File.pathSeparator);
        }

        File gameClassesDir = new File(gameDir, GAME_CLASSES_DIR);
        if (gameClassesDir.isDirectory()) {
            cpBuilder.append(gameClassesDir.getAbsolutePath()).append(File.pathSeparator);
        }

        cpBuilder.append(gameDir).append(File.separator).append("versions").append(File.separator).append(jar);

        // ================= JAR DELLA VERSIONE PARENT (Fabric/Forge/NeoForge) =================
        // I profili mod loader hanno "inheritsFrom": il loro jar e' un
        // segnaposto vuoto, mentre il vero client Minecraft e' nel jar della
        // versione parent (es. "26.2.jar"). Senza questo, Fabric loader non
        // riesce a localizzare il gioco ("Minecraft game provider couldn't
        // locate the game") perche' nel classpath non c'e' il jar vero.
        String parentId = readInheritsFrom(jarFile);
        if (parentId != null) {
            File parentJar = new File(gameDir + File.separator + "versions" + File.separator + parentId + ".jar");
            if (parentJar.isFile()) {
                cpBuilder.append(File.pathSeparator).append(parentJar.getAbsolutePath());
                log(t("logParentJar") + parentJar.getName());
            } else {
                log(String.format(t("logParentJarMissing"), parentId));
            }
        }

        for (File libJar : libResult.classpathJars) {
            cpBuilder.append(File.pathSeparator).append(libJar.getAbsolutePath());
        }

        cpBuilder.append(File.pathSeparator).append(gameDir);
        cmd.add(cpBuilder.toString());

        String entry = getEntry(jar);
        cmd.add(entry);
        if (autoJava) {
            warnIfClassTooNew(entry, libResult.javaMajorVersion);
        }

        log(t("logLaunchHeader"));
        log(t("logJar") + jar);
        log(t("logEntry") + entry);
        log(t("logDimensions") + width + "x" + height + t("logResizableSuffix") + resizable + ")");
        log(cmd.toString());

        progressBar.setIndeterminate(SEG_GAME, t("progGameStarting"));

        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.directory(versionGameDir);
            pb.redirectErrorStream(true);
            Process process = pb.start();
            watchGameProcess(process);
        } catch (Exception e) {
            log(t("logError") + e.getMessage());
            progressBar.fail(t("progFailed"));
        }
    }

    /**
     * Dopo l'avvio legge logs/latest.log del gioco e dice se il resource pack della skin e' stato
     * davvero caricato; altrimenti riporta le righe del gioco che parlano del pack (es. "Removed
     * resource pack ... because it is no longer compatible"), che spiegano subito il motivo.
     */
    private void startSkinPackCheck(File versionGameDir) {
        final long started = System.currentTimeMillis();
        final File latest = new File(new File(versionGameDir, "logs"), "latest.log");
        Thread t = new Thread(() -> {
            try {
                for (int i = 0; i < 60; i++) {   // fino a ~2 minuti
                    Thread.sleep(2000);
                    if (!latest.isFile() || latest.lastModified() < started - 2000) continue;
                    String text = new String(java.nio.file.Files.readAllBytes(latest.toPath()),
                            java.nio.charset.StandardCharsets.UTF_8);
                    String reload = null;
                    List<String> mentions = new ArrayList<>();
                    for (String line : text.split("\\r?\\n")) {
                        if (line.contains("Reloading ResourceManager")) reload = line;
                        if (line.contains(SkinManager.PACK_FILE) && mentions.size() < 6) mentions.add(line.trim());
                    }
                    if (reload == null) continue;   // il gioco non e' ancora arrivato al caricamento risorse
                    if (reload.contains(SkinManager.PACK_FILE)) {
                        log(this.t("skinCheckLoaded"));
                    } else {
                        log(this.t("skinCheckMissing"));
                        log("  " + reload.trim());
                        for (String m : mentions) log("  " + m);
                    }
                    return;
                }
            } catch (Exception ignored) {
                // la verifica e' solo informativa
            }
        }, "skin-pack-check");
        t.setDaemon(true);
        t.start();
    }

    /** Scrive nel log dove il gioco cerchera' le mod e segnala quelle di un altro loader. */
    private void logModProblems(ModLoaderKind kind, File versionGameDir) {
        ModManager mm = new ModManager(versionGameDir.getPath(), this::log);
        List<ModManager.ModEntry> mods = mm.listMods();
        int active = 0;
        for (ModManager.ModEntry m : mods) if (m.enabled) active++;
        log("Mod / Mods: " + active + " attive in " + mm.getModsDir().getPath());
        for (String problem : mm.incompatibilities(kind)) log("ATTENZIONE: " + problem);
    }

    private static boolean usesProfileLaunch(String mainClass, String parentId) {
        if (mainClass == null || parentId == null) return false;
        return !mainClass.equals(VANILLA_MAIN) && !mainClass.equals(FABRIC_MAIN);
    }

    /**
     * Avvio "alla launcher ufficiale": mainClass, argomenti JVM e di gioco vengono dal
     * version json del profilo (fuso con il parent). Cosi' funzionano Forge/NeoForge moderni
     * (BootstrapLauncher + module path), Forge legacy (LaunchWrapper) e Quilt senza
     * che il launcher debba conoscere i dettagli di ciascuno.
     */
    private void launchFromProfile(List<String> cmd, String jar, String versionName, String parentId,
                                   LibraryManager.Result libResult, AssetManager.Result assetsResult,
                                   int width, int height, String username) {
        Map<String, Object> json = libResult.versionJson;

        // Cartella di gioco del loader: istanza propria, cosi' mods/ non si mescola con altri loader.
        File instanceDir = launchExtras.gameDir;
        instanceDir.mkdirs();
        log("Cartella di gioco / Game folder: " + instanceDir.getAbsolutePath());

        // Classpath: librerie del profilo + (solo se NON modulare) il jar vanilla del parent.
        // Nei profili modulari il client patchato e' una libreria generata dall'installer.
        boolean modular = LaunchProfile.isModular(json);
        List<String> cp = new ArrayList<>();
        for (File libJar : libResult.classpathJars) cp.add(libJar.getAbsolutePath());
        if (!modular) {
            File parentJar = new File(gameDir + File.separator + "versions" + File.separator + parentId + ".jar");
            if (parentJar.isFile()) {
                cp.add(parentJar.getAbsolutePath());
                log(t("logParentJar") + parentJar.getName());
            } else {
                log(String.format(t("logParentJarMissing"), parentId));
            }
        }
        String classpath = String.join(File.pathSeparator, cp);

        String versionType = MinimalJson.asString(json.get("type"));
        Map<String, String> vars = new HashMap<>();
        vars.put("auth_player_name", username);
        vars.put("version_name", versionName);
        vars.put("game_directory", instanceDir.getAbsolutePath());
        vars.put("assets_root", assetsResult.assetsDir.getAbsolutePath());
        vars.put("game_assets", assetsResult.assetsDir.getAbsolutePath());
        vars.put("assets_index_name", assetsResult.assetIndexId);
        vars.put("auth_uuid", launchSession != null ? launchSession.uuid : "00000000-0000-0000-0000-000000000000");
        vars.put("auth_access_token", launchSession != null ? launchSession.accessToken : "0");
        vars.put("auth_session", "0");
        vars.put("clientid", "0");
        vars.put("auth_xuid", "0");
        vars.put("user_type", launchSession != null ? "msa" : "legacy");
        vars.put("user_properties", "{}");
        vars.put("version_type", versionType == null ? "release" : versionType);
        vars.put("resolution_width", String.valueOf(width));
        vars.put("resolution_height", String.valueOf(height));
        vars.put("launcher_name", "MinecraftCMDLauncher");
        vars.put("launcher_version", "1.0");
        vars.put("natives_directory", libResult.nativesDir.getAbsolutePath());
        vars.put("library_directory", new File(gameDir, "libraries").getAbsolutePath());
        vars.put("classpath_separator", File.pathSeparator);
        vars.put("classpath", classpath);

        LaunchProfile profile = LaunchProfile.build(json, vars, this::log);
        if (profile.mainClass == null) {
            log(t("logError") + "mainClass mancante nel profilo " + versionName);
            progressBar.fail(t("progFailed"));
            return;
        }

        cmd.addAll(profile.jvmArgs);
        // I json vecchi (Forge legacy) non hanno "arguments": aggiungiamo il minimo indispensabile.
        boolean hasLibPath = false;
        boolean hasClasspath = false;
        for (String a : profile.jvmArgs) {
            if (a.startsWith("-Djava.library.path=")) hasLibPath = true;
            if (a.equals("-cp") || a.equals("-classpath") || a.equals("--class-path")) hasClasspath = true;
        }
        if (!hasLibPath) cmd.add("-Djava.library.path=" + libResult.nativesDir.getAbsolutePath());
        cmd.add("-Dorg.lwjgl.librarypath=" + libResult.nativesDir.getAbsolutePath());
        if (!hasClasspath) {
            cmd.add("-cp");
            cmd.add(classpath);
        }
        cmd.add(profile.mainClass);
        cmd.addAll(profile.gameArgs);

        if (autoJavaBox.isSelected()) {
            warnIfClassTooNew(profile.mainClass, libResult.javaMajorVersion);
        }

        log(t("logLaunchHeader"));
        log(t("logJar") + jar);
        log(t("logEntry") + profile.mainClass);
        log(t("logDimensions") + width + "x" + height);
        log(cmd.toString());

        progressBar.setIndeterminate(SEG_GAME, t("progGameStarting"));

        try {
            ProcessBuilder pb = new ProcessBuilder(cmd);
            pb.directory(instanceDir);
            pb.redirectErrorStream(true);
            Process process = pb.start();
            watchGameProcess(process);
        } catch (Exception e) {
            log(t("logError") + e.getMessage());
            progressBar.fail(t("progFailed"));
        }
    }

    /**
     * Legge "inheritsFrom" dal json della versione (flat o in sottocartella).
     * Ritorna null se non e' un profilo mod loader o se il json non si legge.
     */
    private String readInheritsFrom(File jarFile) {
        String id = jarFile.getName().replaceFirst("(?i)\\.jar$", "");

        File flat = new File(gameDir + File.separator + "versions" + File.separator + id + ".json");
        File sub = new File(gameDir + File.separator + "versions" + File.separator + id
                + File.separator + id + ".json");
        File json = flat.isFile() ? flat : sub;

        if (!json.isFile()) return null;

        try {
            String text = new String(java.nio.file.Files.readAllBytes(json.toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
            Map<String, Object> obj = MinimalJson.parseObject(text);
            return MinimalJson.asString(obj.get("inheritsFrom"));
        } catch (Exception e) {
            log("Impossibile leggere inheritsFrom da " + json.getName() + ": " + e.getMessage());
            return null;
        }
    }

    private static final String[][] GAME_STAGES = {
            {"LWJGL Version", "Backend library"},
            {"Setting user"},
            {"Reloading ResourceManager", "Narrator library"},
            {"OpenAL initialized"},
            {"Sound engine started"},
    };
    private static final long GAME_FALLBACK_MS = 45_000;

    private static int detectGameStage(String line) {
        for (int stage = GAME_STAGES.length - 1; stage >= 0; stage--) {
            for (String marker : GAME_STAGES[stage]) {
                if (line.contains(marker)) return stage;
            }
        }
        return -1;
    }

    private void watchGameProcess(Process process) {
        final AtomicBoolean finished = new AtomicBoolean(false);

        Thread reader = new Thread(() -> {
            int reached = -1;
            try (BufferedReader br = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    System.out.println(line);
                    if (finished.get()) continue;

                    int stage = detectGameStage(line);
                    if (stage > reached) {
                        reached = stage;
                        if (stage == GAME_STAGES.length - 1) {
                            if (finished.compareAndSet(false, true)) {
                                progressBar.complete(SEG_GAME, t("progGameReady"));
                            }
                        } else {
                            progressBar.setProgress(SEG_GAME, stage + 1, GAME_STAGES.length,
                                    String.format(t("progGameLoading"), stage + 1, GAME_STAGES.length));
                        }
                    }
                }
            } catch (IOException ignored) {
            }

            int exitCode;
            try {
                exitCode = process.waitFor();
            } catch (InterruptedException e) {
                return;
            }
            if (finished.compareAndSet(false, true)) {
                if (exitCode == 0) {
                    progressBar.complete(SEG_GAME, t("progGameReady"));
                } else {
                    progressBar.fail(String.format(t("progGameCrashed"), exitCode));
                }
            }
        }, "game-output");
        reader.setDaemon(true);
        reader.start();

        Thread fallback = new Thread(() -> {
            try {
                boolean exited = process.waitFor(GAME_FALLBACK_MS, TimeUnit.MILLISECONDS);
                if (!exited && finished.compareAndSet(false, true)) {
                    progressBar.complete(SEG_GAME, t("progGameReady"));
                }
            } catch (InterruptedException ignored) {
            }
        }, "game-fallback");
        fallback.setDaemon(true);
        fallback.start();
    }

    private static final String GAME_CLASSES_DIR = "game-classes";

    private void warnIfClassTooNew(String entryClass, int runtimeJavaMajor) {
        if (!"MinecraftAppletWrapper".equals(entryClass)) return;

        File classFile = new File(new File(gameDir, GAME_CLASSES_DIR), entryClass + ".class");
        if (!classFile.isFile()) {
            classFile = new File(gameDir, entryClass + ".class");
        }
        if (!classFile.isFile()) return;

        try (java.io.DataInputStream in = new java.io.DataInputStream(new java.io.FileInputStream(classFile))) {
            if (in.readInt() != 0xCAFEBABE) return;
            in.readUnsignedShort();
            int classJava = in.readUnsignedShort() - 44;
            if (classJava > runtimeJavaMajor) {
                log(String.format(t("logClassTooNew"), classFile.getName(), classJava, runtimeJavaMajor));
            }
        } catch (IOException ignored) {
        }
    }

    private String getEntry(String jar) {
        String rubyDungClass = findRubyDungClass(
                new File(gameDir + File.separator + "versions" + File.separator + jar)
        );

        if (rubyDungClass != null) {
            log(String.format(t("logRubyDungDetected"), rubyDungClass));
            return rubyDungClass;
        }

        return "MinecraftAppletWrapper";
    }

    private String findRubyDungClass(File jarFile) {
        if (!jarFile.isFile()) {
            return null;
        }

        try (ZipFile zip = new ZipFile(jarFile)) {
            Enumeration<? extends ZipEntry> entries = zip.entries();

            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();

                if (entry.isDirectory()) {
                    continue;
                }

                String name = entry.getName();
                String simpleName = name.substring(name.lastIndexOf('/') + 1);

                if (simpleName.equals("RubyDung.class")) {
                    return name.substring(0, name.length() - ".class".length())
                            .replace('/', '.');
                }
            }
        } catch (Exception e) {
            log(String.format(t("logJarReadError"), jarFile.getName(), e.getMessage()));
        }

        return null;
    }

    private boolean needsLegacyOpenglFlags(File jarFile) {
        String hash = computeFileSha256(jarFile);
        return hash != null && LEGACY_OPENGL_JAR_SHA256.contains(hash);
    }

    private String computeFileSha256(File file) {
        if (!file.isFile()) {
            return null;
        }

        try (java.io.FileInputStream fis = new java.io.FileInputStream(file)) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[8192];
            int read;

            while ((read = fis.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }

            byte[] hashBytes = digest.digest();
            StringBuilder sb = new StringBuilder(hashBytes.length * 2);

            for (byte b : hashBytes) {
                sb.append(String.format("%02x", b));
            }

            return sb.toString();
        } catch (Exception e) {
            log(String.format(t("logJarReadError"), file.getName(), e.getMessage()));
            return null;
        }
    }

    public static void main(String[] args) {
        try {
            for (UIManager.LookAndFeelInfo info : UIManager.getInstalledLookAndFeels()) {
                if ("Nimbus".equals(info.getName())) {
                    UIManager.setLookAndFeel(info.getClassName());
                    break;
                }
            }
        } catch (Exception ignored) {
        }
        SwingUtilities.invokeLater(MinecraftCMDLauncherGUI::new);
    }
}