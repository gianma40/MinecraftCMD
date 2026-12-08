import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.Function;

/**
 * Visualizzatore dei log del gioco: latest.log, i crash report e gli hs_err (crash della JVM)
 * della cartella di gioco in uso. Filtro "solo problemi", copia negli appunti, apri cartella.
 */
public final class GameLogDialog extends JDialog {

    private static final class Entry {
        final File file;
        final String label;

        Entry(File file, String label) {
            this.file = file;
            this.label = label;
        }

        @Override public String toString() { return label; }
    }

    private final File gameDir;
    private final Function<String, String> t;
    private final JComboBox<Entry> fileBox = new JComboBox<>();
    private final JTextArea area = new JTextArea();
    private final JCheckBox onlyProblems;
    private String fullText = "";

    public GameLogDialog(JFrame owner, File gameDir, Function<String, String> t) {
        super(owner, t.apply("logViewerTitle"), false);
        this.gameDir = gameDir;
        this.t = t;
        setSize(900, 560);
        setLocationRelativeTo(owner);
        setLayout(new BorderLayout(0, 6));

        area.setEditable(false);
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        onlyProblems = new JCheckBox(t.apply("logViewerOnlyProblems"));
        JButton refresh = new JButton(t.apply("modRefresh"));
        JButton copy = new JButton(t.apply("logViewerCopy"));
        JButton open = new JButton(t.apply("modOpenFolder"));

        JPanel top = new JPanel(new BorderLayout(8, 0));
        top.setBorder(new EmptyBorder(10, 10, 0, 10));
        top.add(fileBox, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(onlyProblems);
        buttons.add(refresh);
        buttons.add(copy);
        buttons.add(open);
        top.add(buttons, BorderLayout.EAST);
        add(top, BorderLayout.NORTH);

        JScrollPane scroll = new JScrollPane(area);
        scroll.setBorder(new EmptyBorder(0, 10, 10, 10));
        add(scroll, BorderLayout.CENTER);

        fileBox.addActionListener(e -> loadSelected());
        onlyProblems.addActionListener(e -> applyFilter());
        refresh.addActionListener(e -> reload());
        copy.addActionListener(e -> Toolkit.getDefaultToolkit().getSystemClipboard()
                .setContents(new StringSelection(area.getText()), null));
        open.addActionListener(e -> {
            try {
                Desktop.getDesktop().open(gameDir);
            } catch (Exception ex) {
                JOptionPane.showMessageDialog(this, gameDir.getPath());
            }
        });

        reload();
        setVisible(true);
    }

    private void reload() {
        fileBox.removeAllItems();
        List<Entry> entries = new ArrayList<>();
        File latest = new File(new File(gameDir, "logs"), "latest.log");
        if (latest.isFile()) entries.add(new Entry(latest, "logs/latest.log"));
        entries.addAll(newest(new File(gameDir, "crash-reports"), ".txt", "crash-reports/"));
        entries.addAll(newest(gameDir, ".log", ""));   // hs_err_pid*.log scritti nella cartella di gioco
        if (entries.isEmpty()) {
            fullText = t.apply("logViewerNone");
            area.setText(fullText);
            return;
        }
        for (Entry e : entries) fileBox.addItem(e);
    }

    private static List<Entry> newest(File dir, String ext, String prefix) {
        List<Entry> out = new ArrayList<>();
        File[] files = dir.listFiles((d, n) -> n.endsWith(ext) && (prefix.isEmpty() ? n.startsWith("hs_err") : true));
        if (files == null) return out;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
        for (int i = 0; i < Math.min(files.length, 15); i++) out.add(new Entry(files[i], prefix + files[i].getName()));
        return out;
    }

    private void loadSelected() {
        Entry e = (Entry) fileBox.getSelectedItem();
        if (e == null) return;
        try {
            // i log possono essere grandi: leggiamo solo la coda (ultimi ~2 MB)
            long len = e.file.length();
            byte[] data;
            try (java.io.RandomAccessFile raf = new java.io.RandomAccessFile(e.file, "r")) {
                long start = Math.max(0, len - 2L * 1024 * 1024);
                data = new byte[(int) (len - start)];
                raf.seek(start);
                raf.readFully(data);
            }
            fullText = new String(data, StandardCharsets.UTF_8);
        } catch (Exception ex) {
            fullText = ex.getMessage();
        }
        applyFilter();
    }

    private void applyFilter() {
        if (!onlyProblems.isSelected()) {
            area.setText(fullText);
        } else {
            StringBuilder sb = new StringBuilder();
            for (String line : fullText.split("\\r?\\n")) {
                if (isProblem(line)) sb.append(line).append('\n');
            }
            area.setText(sb.length() == 0 ? t.apply("logViewerNoProblems") : sb.toString());
        }
        area.setCaretPosition(onlyProblems.isSelected() ? 0 : area.getDocument().getLength());
    }

    static boolean isProblem(String line) {
        return line.contains("/ERROR]") || line.contains("/WARN]") || line.contains("Exception")
                || line.contains("Caused by") || line.startsWith("\tat ") || line.contains("FATAL");
    }
}
