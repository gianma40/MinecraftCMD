import javax.swing.Icon;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;

/**
 * Stellina disegnata con Java2D (piena = preferita, vuota = non preferita).
 * Non dipende da nessun font: i simboli Unicode ★/☆ in certi font/L&F non
 * esistono e il JButton li sostituiva con "...".
 */
public final class StarIcon implements Icon {

    private static final Color GOLD = new Color(0xF2B01E);
    private static final Color GOLD_EDGE = new Color(0xB8830A);
    private static final Color OUTLINE = new Color(0x6B7280);

    private final boolean filled;
    private final int size;

    public StarIcon(boolean filled, int size) {
        this.filled = filled;
        this.size = size;
    }

    /** Icona trasparente della stessa dimensione, per allineare le righe senza stella. */
    public static Icon spacer(int size) {
        return new Icon() {
            @Override public void paintIcon(Component c, Graphics g, int x, int y) { }
            @Override public int getIconWidth() { return size; }
            @Override public int getIconHeight() { return size; }
        };
    }

    @Override
    public int getIconWidth() {
        return size;
    }

    @Override
    public int getIconHeight() {
        return size;
    }

    @Override
    public void paintIcon(Component c, Graphics g, int x, int y) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

            double outer = size / 2.0 - 1.0;
            double inner = outer * 0.42;
            double cx = x + size / 2.0;
            double cy = y + size / 2.0 + outer * 0.06;

            Path2D.Double star = new Path2D.Double();
            for (int i = 0; i < 10; i++) {
                double angle = -Math.PI / 2 + i * Math.PI / 5;
                double r = (i % 2 == 0) ? outer : inner;
                double px = cx + Math.cos(angle) * r;
                double py = cy + Math.sin(angle) * r;
                if (i == 0) star.moveTo(px, py);
                else star.lineTo(px, py);
            }
            star.closePath();

            boolean enabled = c == null || c.isEnabled();
            if (filled) {
                g2.setColor(enabled ? GOLD : new Color(0xD9CBA0));
                g2.fill(star);
                g2.setColor(enabled ? GOLD_EDGE : new Color(0xB5AA8A));
            } else {
                g2.setColor(enabled ? OUTLINE : new Color(0xB5BAC2));
            }
            g2.setStroke(new BasicStroke(filled ? 1.0f : 1.4f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g2.draw(star);
        } finally {
            g2.dispose();
        }
    }
}
