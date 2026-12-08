import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;

/**
 * Finestrella per operazioni lunghe (riparazione, importazione...): stato, barra di avanzamento e log.
 * Si apre in modalita' bloccante ma l'operazione gira in un thread a parte; la finestra si puo' chiudere
 * solo a operazione finita, cosi' non si interrompe nulla a meta'.
 */
public final class ProgressDialog extends JDialog {

    public interface Task {
        /** Ritorna il messaggio finale (anche multilinea); un'eccezione viene mostrata come errore. */
        String run(ProgressDialog dialog) throws Exception;
    }

    private final JLabel statusLabel = new JLabel(" ");
    private final JProgressBar bar = new JProgressBar();
    private final JTextArea logArea = new JTextArea();
    private final JButton closeButton;
    private boolean finished;

    private ProgressDialog(Window owner, String title, String closeText) {
        super(owner, title, ModalityType.APPLICATION_MODAL);
        setSize(620, 380);
        setLocationRelativeTo(owner);
        setDefaultCloseOperation(DO_NOTHING_ON_CLOSE);
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowClosing(java.awt.event.WindowEvent e) {
                if (finished) dispose();
            }
        });
        setLayout(new BorderLayout(0, 8));

        JPanel top = new JPanel(new BorderLayout(0, 6));
        top.setBorder(new EmptyBorder(12, 12, 0, 12));
        top.add(statusLabel, BorderLayout.NORTH);
        bar.setIndeterminate(true);
        top.add(bar, BorderLayout.CENTER);
        add(top, BorderLayout.NORTH);

        logArea.setEditable(false);
        logArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        JScrollPane sp = new JScrollPane(logArea);
        sp.setBorder(new EmptyBorder(0, 12, 0, 12));
        add(sp, BorderLayout.CENTER);

        closeButton = new JButton(closeText);
        closeButton.setEnabled(false);
        closeButton.addActionListener(e -> dispose());
        JPanel bottom = new JPanel(new FlowLayout(FlowLayout.RIGHT, 12, 8));
        bottom.add(closeButton);
        add(bottom, BorderLayout.SOUTH);
    }

    /** Mostra la finestra, esegue il task in un thread e ritorna quando l'utente la chiude. */
    public static void run(Window owner, String title, String closeText, String errorPrefix, Task task) {
        ProgressDialog d = new ProgressDialog(owner, title, closeText);
        Thread worker = new Thread(() -> {
            try {
                String msg = task.run(d);
                d.finish(msg, false);
            } catch (Throwable e) {
                d.finish(errorPrefix + (e.getMessage() != null ? e.getMessage() : e.toString()), true);
            }
        }, "progress-task");
        worker.setDaemon(true);
        worker.start();
        d.setVisible(true);
    }

    public void status(String s) {
        SwingUtilities.invokeLater(() -> statusLabel.setText(s));
    }

    public void log(String line) {
        SwingUtilities.invokeLater(() -> {
            logArea.append(line + "\n");
            logArea.setCaretPosition(logArea.getDocument().getLength());
        });
    }

    public void progress(long done, long total) {
        SwingUtilities.invokeLater(() -> {
            if (total > 0) {
                bar.setIndeterminate(false);
                bar.setMaximum(1000);
                bar.setValue((int) Math.min(1000, done * 1000 / total));
            } else {
                bar.setIndeterminate(true);
            }
        });
    }

    private void finish(String message, boolean error) {
        SwingUtilities.invokeLater(() -> {
            finished = true;
            bar.setIndeterminate(false);
            bar.setMaximum(1000);
            bar.setValue(error ? 0 : 1000);
            statusLabel.setText(error ? "!" : "OK");
            if (message != null && !message.isEmpty()) logArea.append("\n" + message + "\n");
            logArea.setCaretPosition(logArea.getDocument().getLength());
            closeButton.setEnabled(true);
        });
    }
}
