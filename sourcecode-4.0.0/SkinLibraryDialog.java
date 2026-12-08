import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Comparator;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Archivio delle skin: elenco con anteprima 3D, aggiunta da file, download dal nome di un account premium,
 * scelta della skin da usare e comandi /skin pronti da copiare per i server con SkinsRestorer.
 */
public final class SkinLibraryDialog extends JDialog {

    private final File dir;
    private final Function<String, String> t;
    private final Consumer<File> onUse;
    private final Runnable onChanged;
    private final DefaultListModel<File> model = new DefaultListModel<>();
    private final JList<File> list = new JList<>(model);
    private final SkinViewer viewer = new SkinViewer();
    private final JLabel info = new JLabel(" ");
    private final JLabel status = new JLabel(" ");
    private final JTextField nameField = new JTextField(14);

    public SkinLibraryDialog(JFrame owner, File dir, String selectedPath, Function<String, String> t,
                             Consumer<File> onUse, Runnable onChanged) {
        super(owner, t.apply("slTitle"), true);
        this.dir = dir;
        this.t = t;
        this.onUse = onUse;
        this.onChanged = onChanged;
        setSize(760, 520);
        setLocationRelativeTo(owner);
        setLayout(new BorderLayout(10, 0));
        ((JComponent) getContentPane()).setBorder(new EmptyBorder(10, 10, 10, 10));

        list.setCellRenderer(new DefaultListCellRenderer() {
            @Override
            public Component getListCellRendererComponent(JList<?> l, Object v, int i, boolean sel, boolean focus) {
                JLabel c = (JLabel) super.getListCellRendererComponent(l, v, i, sel, focus);
                c.setText(((File) v).getName().replaceFirst("(?i)\\.png$", ""));
                return c;
            }
        });
        list.addListSelectionListener(e -> showSelected());
        JScrollPane sp = new JScrollPane(list);
        sp.setPreferredSize(new Dimension(220, 100));
        add(sp, BorderLayout.WEST);

        viewer.setPreferredSize(new Dimension(190, 270));
        viewer.setMinimumSize(new Dimension(190, 270));
        JPanel center = new JPanel(new BorderLayout(0, 6));
        center.add(viewer, BorderLayout.CENTER);
        center.add(info, BorderLayout.SOUTH);
        add(center, BorderLayout.CENTER);

        JPanel side = new JPanel();
        side.setLayout(new BoxLayout(side, BoxLayout.Y_AXIS));
        JButton use = new JButton(t.apply("slUse"));
        JButton addFile = new JButton(t.apply("slAddFile"));
        JButton delete = new JButton(t.apply("modRemove"));
        JButton download = new JButton(t.apply("slDownload"));
        JButton cmdSet = new JButton(t.apply("slCopySet"));
        JButton cmdUrl = new JButton(t.apply("slCopyUrl"));
        for (JButton b : new JButton[]{use, addFile, delete, download, cmdSet, cmdUrl}) {
            b.setAlignmentX(Component.LEFT_ALIGNMENT);
            b.setMaximumSize(new Dimension(Integer.MAX_VALUE, b.getPreferredSize().height));
        }
        JLabel dlLabel = new JLabel(t.apply("slPremiumName"));
        dlLabel.setAlignmentX(Component.LEFT_ALIGNMENT);
        nameField.setAlignmentX(Component.LEFT_ALIGNMENT);
        nameField.setMaximumSize(new Dimension(Integer.MAX_VALUE, nameField.getPreferredSize().height));
        JLabel hint = new JLabel("<html><font color='gray'>" + t.apply("slSkinsRestorerHint") + "</font></html>");
        hint.setAlignmentX(Component.LEFT_ALIGNMENT);
        status.setAlignmentX(Component.LEFT_ALIGNMENT);

        side.add(use);
        side.add(Box.createVerticalStrut(6));
        side.add(addFile);
        side.add(Box.createVerticalStrut(6));
        side.add(delete);
        side.add(Box.createVerticalStrut(14));
        side.add(dlLabel);
        side.add(nameField);
        side.add(Box.createVerticalStrut(4));
        side.add(download);
        side.add(Box.createVerticalStrut(14));
        side.add(cmdSet);
        side.add(Box.createVerticalStrut(6));
        side.add(cmdUrl);
        side.add(Box.createVerticalStrut(6));
        side.add(hint);
        side.add(Box.createVerticalStrut(8));
        side.add(status);
        side.setPreferredSize(new Dimension(230, 100));
        add(side, BorderLayout.EAST);

        use.addActionListener(e -> {
            File f = list.getSelectedValue();
            if (f != null) { onUse.accept(f); dispose(); }
        });
        addFile.addActionListener(e -> addFromFile());
        delete.addActionListener(e -> deleteSelected());
        download.addActionListener(e -> downloadByName());
        nameField.addActionListener(e -> downloadByName());
        cmdSet.addActionListener(e -> copyCommand(false));
        cmdUrl.addActionListener(e -> copyCommand(true));

        reload(selectedPath);
        setVisible(true);
    }

    private void reload(String selectPath) {
        model.clear();
        File[] files = dir.listFiles((d, n) -> n.toLowerCase().endsWith(".png"));
        if (files != null) {
            Arrays.sort(files, Comparator.comparing(f -> f.getName().toLowerCase()));
            for (File f : files) model.addElement(f);
        }
        if (selectPath != null) {
            for (int i = 0; i < model.size(); i++) {
                if (model.get(i).getAbsolutePath().equals(selectPath)) { list.setSelectedIndex(i); return; }
            }
        }
        if (!model.isEmpty()) list.setSelectedIndex(0);
        else showSelected();
    }

    private void showSelected() {
        File f = list.getSelectedValue();
        viewer.setSkin(f);
        info.setText(f == null ? " " : t.apply(viewer.isSlimModel() ? "skinModelSlim" : "skinModelClassic"));
    }

    private void addFromFile() {
        JFileChooser chooser = new JFileChooser();
        chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("PNG", "png"));
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        File f = chooser.getSelectedFile();
        try {
            if (javax.imageio.ImageIO.read(f) == null) throw new IOException(t.apply("skinInvalidFile"));
            dir.mkdirs();
            File target = new File(dir, SafeFiles.safeName(f.getName().replaceFirst("(?i)\\.png$", "")) + ".png");
            Files.copy(f.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
            reload(target.getAbsolutePath());
            if (onChanged != null) onChanged.run();
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, ex.getMessage());
        }
    }

    private void deleteSelected() {
        File f = list.getSelectedValue();
        if (f == null) return;
        if (JOptionPane.showConfirmDialog(this, String.format(t.apply("ctConfirmRemove"), f.getName()),
                t.apply("slTitle"), JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
        f.delete();
        reload(null);
        if (onChanged != null) onChanged.run();
    }

    private void downloadByName() {
        final String name = nameField.getText().trim();
        if (name.isEmpty()) return;
        status.setText(t.apply("slDownloading"));
        new Thread(() -> {
            try {
                File f = new MojangSkins().download(name, dir);
                SwingUtilities.invokeLater(() -> {
                    status.setText(t.apply("slDownloaded") + f.getName());
                    reload(f.getAbsolutePath());
                    if (onChanged != null) onChanged.run();
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> status.setText("<html>" + ex.getMessage() + "</html>"));
            }
        }, "skin-download").start();
    }

    private void copyCommand(boolean url) {
        File f = list.getSelectedValue();
        if (f == null) return;
        String name = f.getName().replaceFirst("(?i)\\.png$", "");
        String cmd;
        if (url) {
            String u = JOptionPane.showInputDialog(this, t.apply("slAskUrl"));
            if (u == null || u.trim().isEmpty()) return;
            cmd = "/skin url " + u.trim();
        } else {
            cmd = "/skin set " + name;
        }
        Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(cmd), null);
        status.setText(t.apply("slCopied") + cmd);
    }
}
