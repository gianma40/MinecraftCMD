import javax.swing.JComponent;
import javax.swing.SwingUtilities;
import javax.swing.Timer;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.RoundRectangle2D;
import java.util.Arrays;

/**
 * Barra di caricamento a sezioni: ogni fase (librerie, natives, assets,
 * avvio del gioco...) ha il suo segmento con etichetta, la larghezza e'
 * proporzionale al "peso" dato alla fase.
 *
 * Tutti i metodi pubblici si possono chiamare da qualsiasi thread: passano
 * da soli all'EDT.
 *
 * Stati di un segmento: in attesa (grigio), attivo (blu, a percentuale
 * oppure animato se non conosciamo il totale), completato (verde), fallito (rosso).
 */
public final class SegmentedProgressBar extends JComponent {

    private enum State { PENDING, ACTIVE, DONE, FAILED }

    private static final Color TRACK = new Color(0xD9DDE3);
    private static final Color ACTIVE = new Color(0x3B82F6);
    private static final Color DONE = new Color(0x22A559);
    private static final Color FAILED = new Color(0xE5484D);
    private static final Color MUTED = new Color(0x8A93A0);

    private static final int PAD = 2;
    private static final int GAP = 4;
    private static final int BAR_HEIGHT = 12;

    private final int[] weights;
    private final String[] labels;
    private final State[] states;
    private final double[] fractions;
    private final boolean[] indeterminate;

    private String detail = "";
    private String idleText = "";
    private int phase = 0;

    private final Timer animator = new Timer(33, e -> {
        phase += 4;
        repaint();
    });

    public SegmentedProgressBar(String[] labels, int[] weights) {
        if (labels.length != weights.length) {
            throw new IllegalArgumentException("labels e weights devono avere la stessa lunghezza");
        }
        this.labels = Arrays.copyOf(labels, labels.length);
        this.weights = Arrays.copyOf(weights, weights.length);
        this.states = new State[labels.length];
        this.fractions = new double[labels.length];
        this.indeterminate = new boolean[labels.length];
        Arrays.fill(states, State.PENDING);
        setOpaque(false);
    }

    @Override
    public Dimension getPreferredSize() {
        return new Dimension(400, 64);
    }

    @Override
    public Dimension getMinimumSize() {
        return new Dimension(200, 64);
    }

    // ================= API (thread-safe) =================

    public void setLabels(String... newLabels) {
        onEdt(() -> {
            for (int i = 0; i < labels.length && i < newLabels.length; i++) {
                labels[i] = newLabels[i];
            }
            repaint();
        });
    }

    /** Testo mostrato quando non c'e' nessuna operazione in corso. */
    public void setIdleText(String text) {
        onEdt(() -> {
            idleText = text == null ? "" : text;
            repaint();
        });
    }

    public void reset() {
        onEdt(() -> {
            Arrays.fill(states, State.PENDING);
            Arrays.fill(fractions, 0);
            Arrays.fill(indeterminate, false);
            detail = "";
            updateAnimator();
            repaint();
        });
    }

    /** Segmento attivo con avanzamento noto. total <= 0 significa "niente da fare": segmento completato. */
    public void setProgress(int seg, int done, int total, String text) {
        onEdt(() -> {
            if (!valid(seg)) return;
            finishBefore(seg);
            if (total <= 0 || done >= total) {
                states[seg] = State.DONE;
                fractions[seg] = 1;
            } else {
                states[seg] = State.ACTIVE;
                fractions[seg] = Math.max(0, Math.min(1, done / (double) total));
            }
            indeterminate[seg] = false;
            detail = text == null ? "" : text;
            updateAnimator();
            repaint();
        });
    }

    /** Segmento attivo con durata sconosciuta: mostra un'animazione. */
    public void setIndeterminate(int seg, String text) {
        onEdt(() -> {
            if (!valid(seg)) return;
            finishBefore(seg);
            states[seg] = State.ACTIVE;
            indeterminate[seg] = true;
            detail = text == null ? "" : text;
            updateAnimator();
            repaint();
        });
    }

    /** Segna il segmento come completato (e quelli precedenti). text == null lascia il testo com'e'. */
    public void complete(int seg, String text) {
        onEdt(() -> {
            if (!valid(seg)) return;
            finishBefore(seg);
            states[seg] = State.DONE;
            fractions[seg] = 1;
            indeterminate[seg] = false;
            if (text != null) detail = text;
            updateAnimator();
            repaint();
        });
    }

    /** Segna come fallito il segmento attivo (o il primo non completato). */
    public void fail(String text) {
        onEdt(() -> {
            int target = -1;
            for (int i = 0; i < states.length; i++) {
                if (states[i] == State.ACTIVE) {
                    target = i;
                    break;
                }
            }
            if (target < 0) {
                for (int i = 0; i < states.length; i++) {
                    if (states[i] != State.DONE) {
                        target = i;
                        break;
                    }
                }
            }
            if (target >= 0) {
                states[target] = State.FAILED;
                indeterminate[target] = false;
            }
            detail = text == null ? "" : text;
            updateAnimator();
            repaint();
        });
    }

    // ================= interno =================

    private boolean valid(int seg) {
        return seg >= 0 && seg < states.length;
    }

    private void finishBefore(int seg) {
        for (int i = 0; i < seg; i++) {
            if (states[i] != State.FAILED) {
                states[i] = State.DONE;
                fractions[i] = 1;
                indeterminate[i] = false;
            }
        }
    }

    private void updateAnimator() {
        boolean needed = false;
        for (int i = 0; i < states.length; i++) {
            if (states[i] == State.ACTIVE && indeterminate[i]) {
                needed = true;
                break;
            }
        }
        if (needed && !animator.isRunning()) animator.start();
        if (!needed && animator.isRunning()) animator.stop();
    }

    private static void onEdt(Runnable r) {
        if (SwingUtilities.isEventDispatchThread()) r.run();
        else SwingUtilities.invokeLater(r);
    }

    private double overallFraction() {
        double total = 0;
        double sum = 0;
        for (int i = 0; i < weights.length; i++) {
            total += weights[i];
            if (states[i] == State.DONE) sum += weights[i];
            else if (states[i] == State.ACTIVE && !indeterminate[i]) sum += weights[i] * fractions[i];
        }
        return total <= 0 ? 0 : sum / total;
    }

    private boolean anyStarted() {
        for (State s : states) {
            if (s != State.PENDING) return true;
        }
        return false;
    }

    // ================= disegno =================

    @Override
    protected void paintComponent(Graphics g0) {
        Graphics2D g = (Graphics2D) g0.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            Color text = getForeground() != null ? getForeground() : Color.DARK_GRAY;
            Font base = getFont() != null ? getFont() : g.getFont();
            Font small = base.deriveFont(Font.PLAIN, 12f);
            Font smallBold = small.deriveFont(Font.BOLD);

            int n = weights.length;
            int width = getWidth() - PAD * 2;
            int totalWeight = 0;
            for (int w : weights) totalWeight += w;
            double usable = width - (double) GAP * (n - 1);

            // --- riga di testo in alto: dettaglio a sinistra, percentuale a destra ---
            g.setFont(small);
            FontMetrics fm = g.getFontMetrics();
            int textY = PAD + fm.getAscent();

            boolean failed = false;
            for (State s : states) if (s == State.FAILED) failed = true;

            String shown = anyStarted() ? detail : idleText;
            g.setColor(failed ? FAILED : text);
            g.drawString(clip(shown, fm, width - 50), PAD, textY);

            if (anyStarted()) {
                String pct = (int) Math.round(overallFraction() * 100) + "%";
                g.setColor(MUTED);
                g.drawString(pct, PAD + width - fm.stringWidth(pct), textY);
            }

            // --- segmenti ---
            int barY = PAD + fm.getHeight() + 6;
            double x = PAD;
            for (int i = 0; i < n; i++) {
                double segW = usable * weights[i] / totalWeight;
                Shape shape = new RoundRectangle2D.Double(x, barY, segW, BAR_HEIGHT, BAR_HEIGHT, BAR_HEIGHT);

                g.setColor(TRACK);
                g.fill(shape);

                java.awt.Shape oldClip = g.getClip();
                g.clip(shape);
                switch (states[i]) {
                    case DONE:
                        g.setColor(DONE);
                        g.fill(new java.awt.geom.Rectangle2D.Double(x, barY, segW, BAR_HEIGHT));
                        break;
                    case FAILED:
                        g.setColor(FAILED);
                        g.fill(new java.awt.geom.Rectangle2D.Double(x, barY, segW, BAR_HEIGHT));
                        break;
                    case ACTIVE:
                        if (indeterminate[i]) {
                            double band = Math.max(30, segW * 0.35);
                            double travel = segW + band;
                            double pos = (phase % travel) - band;
                            g.setColor(new Color(ACTIVE.getRed(), ACTIVE.getGreen(), ACTIVE.getBlue(), 60));
                            g.fill(new java.awt.geom.Rectangle2D.Double(x, barY, segW, BAR_HEIGHT));
                            g.setColor(ACTIVE);
                            g.fill(new java.awt.geom.Rectangle2D.Double(x + pos, barY, band, BAR_HEIGHT));
                        } else {
                            g.setColor(ACTIVE);
                            g.fill(new java.awt.geom.Rectangle2D.Double(x, barY, segW * fractions[i], BAR_HEIGHT));
                        }
                        break;
                    default:
                        break;
                }
                g.setClip(oldClip);

                // --- etichetta sotto il segmento ---
                boolean active = states[i] == State.ACTIVE;
                g.setFont(active ? smallBold : small);
                FontMetrics lf = g.getFontMetrics();
                String label = clip(labels[i] == null ? "" : labels[i], lf, (int) segW);
                switch (states[i]) {
                    case DONE: g.setColor(DONE); break;
                    case FAILED: g.setColor(FAILED); break;
                    case ACTIVE: g.setColor(ACTIVE); break;
                    default: g.setColor(MUTED);
                }
                int lx = (int) Math.round(x + (segW - lf.stringWidth(label)) / 2);
                g.drawString(label, lx, barY + BAR_HEIGHT + 6 + lf.getAscent());

                x += segW + GAP;
            }
        } finally {
            g.dispose();
        }
    }

    private static String clip(String s, FontMetrics fm, int maxWidth) {
        if (s == null || fm.stringWidth(s) <= maxWidth) return s == null ? "" : s;
        String ell = "...";
        int end = s.length();
        while (end > 0 && fm.stringWidth(s.substring(0, end) + ell) > maxWidth) end--;
        return s.substring(0, end) + ell;
    }
}
