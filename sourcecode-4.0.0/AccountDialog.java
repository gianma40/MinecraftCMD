import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.io.IOException;
import java.util.function.Function;

/** Gestione dell'account Microsoft: Client ID dell'app Azure, accesso con codice, uscita. */
public final class AccountDialog extends JDialog {

    private final AccountStore store;
    private final Function<String, String> t;
    private final Runnable onChanged;
    private final JTextField clientIdField = new JTextField(36);
    private final JLabel stateLabel = new JLabel(" ");
    private final JLabel codeLabel = new JLabel(" ");
    private final JLabel messageLabel = new JLabel(" ");
    private final JButton loginButton;
    private final JButton logoutButton;
    private volatile boolean cancelled;
    private volatile boolean waiting;

    public AccountDialog(JFrame owner, AccountStore store, Function<String, String> t, Runnable onChanged) {
        super(owner, t.apply("acTitle"), true);
        this.store = store;
        this.t = t;
        this.onChanged = onChanged;
        setSize(640, 440);
        setLocationRelativeTo(owner);
        setLayout(new BorderLayout(0, 8));
        ((JComponent) getContentPane()).setBorder(new EmptyBorder(12, 12, 12, 12));

        JTextArea help = new JTextArea(t.apply("acHelp"));
        help.setEditable(false);
        help.setLineWrap(true);
        help.setWrapStyleWord(true);
        help.setBackground(getBackground());
        add(help, BorderLayout.NORTH);

        JPanel form = new JPanel(new GridBagLayout());
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(4, 0, 4, 8);
        c.anchor = GridBagConstraints.WEST;
        c.gridx = 0; c.gridy = 0;
        form.add(new JLabel(t.apply("acClientId")), c);
        c.gridx = 1; c.weightx = 1; c.fill = GridBagConstraints.HORIZONTAL;
        clientIdField.setText(store.clientId);
        form.add(clientIdField, c);
        c.gridx = 0; c.gridy = 1; c.weightx = 0; c.fill = GridBagConstraints.NONE;
        form.add(new JLabel(t.apply("acStatus")), c);
        c.gridx = 1;
        form.add(stateLabel, c);
        c.gridx = 1; c.gridy = 2;
        codeLabel.setFont(codeLabel.getFont().deriveFont(Font.BOLD, 22f));
        form.add(codeLabel, c);
        c.gridy = 3;
        form.add(messageLabel, c);
        add(form, BorderLayout.CENTER);

        loginButton = new JButton(t.apply("acLogin"));
        logoutButton = new JButton(t.apply("acLogout"));
        JButton close = new JButton(t.apply("vdClose"));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 6, 0));
        buttons.add(loginButton);
        buttons.add(logoutButton);
        buttons.add(close);
        add(buttons, BorderLayout.SOUTH);

        loginButton.addActionListener(e -> login());
        logoutButton.addActionListener(e -> {
            store.logout();
            save();
            refreshState();
            if (onChanged != null) onChanged.run();
        });
        close.addActionListener(e -> { cancelled = true; dispose(); });
        addWindowListener(new java.awt.event.WindowAdapter() {
            @Override public void windowClosing(java.awt.event.WindowEvent e) { cancelled = true; }
        });

        refreshState();
        setVisible(true);
    }

    private void refreshState() {
        stateLabel.setText(store.isLoggedIn() ? t.apply("acLoggedAs") + store.name : t.apply("acNotLoggedIn"));
        logoutButton.setEnabled(store.isLoggedIn() && !waiting);
        loginButton.setEnabled(!waiting);
    }

    private void save() {
        try {
            store.save();
        } catch (IOException ex) {
            messageLabel.setText(ex.getMessage());
        }
    }

    private void login() {
        final String clientId = clientIdField.getText().trim();
        if (!clientId.matches("[0-9a-fA-F-]{36}")) {
            messageLabel.setText(t.apply("acBadClientId"));
            return;
        }
        store.clientId = clientId;
        save();
        cancelled = false;
        waiting = true;
        refreshState();
        messageLabel.setText(t.apply("acContacting"));

        new Thread(() -> {
            try {
                MicrosoftAuth auth = new MicrosoftAuth(clientId);
                MicrosoftAuth.DeviceCode dc = auth.startDeviceLogin();
                SwingUtilities.invokeLater(() -> {
                    codeLabel.setText(dc.userCode);
                    messageLabel.setText("<html>" + t.apply("acEnterCode") + " <b>" + dc.verificationUri + "</b></html>");
                    Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(dc.userCode), null);
                    try {
                        Desktop.getDesktop().browse(new java.net.URI(dc.verificationUri));
                    } catch (Exception ignored) {
                        // senza browser predefinito l'utente apre il link a mano
                    }
                });
                MicrosoftAuth.Session session = auth.waitForLogin(dc, () -> cancelled);
                store.setSession(session);
                save();
                SwingUtilities.invokeLater(() -> {
                    codeLabel.setText(" ");
                    messageLabel.setText(t.apply("acOk"));
                    waiting = false;
                    refreshState();
                    if (onChanged != null) onChanged.run();
                });
            } catch (Exception ex) {
                SwingUtilities.invokeLater(() -> {
                    codeLabel.setText(" ");
                    messageLabel.setText("<html>" + t.apply("acError") + ex.getMessage() + "</html>");
                    waiting = false;
                    refreshState();
                });
            }
        }, "ms-login").start();
    }
}
