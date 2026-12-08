import javax.swing.Icon;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;

/**
 * Bandiera disegnata con Java2D: nessun file immagine da distribuire e
 * nessun problema con le emoji bandiera (che su Windows non si vedono).
 *
 * Il parametro e' il codice PAESE (ISO 3166, es. "it", "gb", "us"), non il
 * codice lingua: l'inglese puo' essere "gb" o "us", il portoghese "pt" o
 * "br". Per aggiungere una bandiera basta un nuovo "case" in paintFlag().
 * Per un codice sconosciuto viene disegnato un rettangolo grigio con la sigla.
 */
public final class FlagIcon implements Icon {

    private final String country;
    private final int w;
    private final int h;

    public FlagIcon(String country, int width) {
        this.country = country == null ? "" : country.toLowerCase();
        this.w = width;
        this.h = Math.round(width * 2f / 3f);
    }

    @Override
    public int getIconWidth() {
        return w;
    }

    @Override
    public int getIconHeight() {
        return h;
    }

    @Override
    public void paintIcon(Component c, Graphics g, int x, int y) {
        Graphics2D g2 = (Graphics2D) g.create();
        try {
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g2.translate(x, y);
            g2.clip(new RoundRectangle2D.Float(0, 0, w, h, 5, 5));
            paintFlag(g2);
        } finally {
            g2.dispose();
        }

        // Sottile bordo, fuori dal clip, per staccare la bandiera dallo sfondo.
        Graphics2D b = (Graphics2D) g.create();
        try {
            b.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            b.translate(x, y);
            b.setColor(new Color(0, 0, 0, 70));
            b.draw(new RoundRectangle2D.Float(0.5f, 0.5f, w - 1, h - 1, 5, 5));
        } finally {
            b.dispose();
        }
    }

    private void paintFlag(Graphics2D g) {
        switch (country) {
            case "it":
                vertical(g, new Color(0x009246), Color.WHITE, new Color(0xCE2B37));
                break;
            case "fr":
                vertical(g, new Color(0x0055A4), Color.WHITE, new Color(0xEF4135));
                break;
            case "de":
                horizontal(g, Color.BLACK, new Color(0xDD0000), new Color(0xFFCE00));
                break;
            case "es": {
                Color red = new Color(0xAA151B);
                g.setColor(red);
                g.fillRect(0, 0, w, h);
                g.setColor(new Color(0xF1BF00));
                g.fillRect(0, h / 4, w, h / 2);
                break;
            }
            case "gb":
                unionJack(g);
                break;
            case "us":
                usa(g);
                break;
            default:
                unknown(g);
        }
    }

    private void vertical(Graphics2D g, Color a, Color b, Color c) {
        int third = w / 3;
        g.setColor(a);
        g.fillRect(0, 0, third, h);
        g.setColor(b);
        g.fillRect(third, 0, third, h);
        g.setColor(c);
        g.fillRect(third * 2, 0, w - third * 2, h);
    }

    private void horizontal(Graphics2D g, Color a, Color b, Color c) {
        int third = h / 3;
        g.setColor(a);
        g.fillRect(0, 0, w, third);
        g.setColor(b);
        g.fillRect(0, third, w, third);
        g.setColor(c);
        g.fillRect(0, third * 2, w, h - third * 2);
    }

    private void unionJack(Graphics2D g) {
        Color blue = new Color(0x012169);
        Color red = new Color(0xC8102E);

        g.setColor(blue);
        g.fillRect(0, 0, w, h);

        // diagonali bianche + diagonali rosse (piu' sottili)
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(h * 0.20f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
        g.drawLine(0, 0, w, h);
        g.drawLine(0, h, w, 0);
        g.setColor(red);
        g.setStroke(new BasicStroke(h * 0.07f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
        g.drawLine(0, 0, w, h);
        g.drawLine(0, h, w, 0);

        // croce bianca + croce rossa
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(h * 0.34f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
        g.drawLine(w / 2, 0, w / 2, h);
        g.drawLine(0, h / 2, w, h / 2);
        g.setColor(red);
        g.setStroke(new BasicStroke(h * 0.20f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
        g.drawLine(w / 2, 0, w / 2, h);
        g.drawLine(0, h / 2, w, h / 2);
    }

    private void usa(Graphics2D g) {
        float stripe = h / 13f;
        for (int i = 0; i < 13; i++) {
            g.setColor(i % 2 == 0 ? new Color(0xB22234) : Color.WHITE);
            int y0 = Math.round(i * stripe);
            int y1 = Math.round((i + 1) * stripe);
            g.fillRect(0, y0, w, y1 - y0);
        }
        int cw = Math.round(w * 0.42f);
        int ch = Math.round(stripe * 7);
        g.setColor(new Color(0x3C3B6E));
        g.fillRect(0, 0, cw, ch);

        // "stelle": piccola griglia di puntini bianchi
        g.setColor(Color.WHITE);
        float d = Math.max(1.4f, w * 0.045f);
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 4; col++) {
                float cx = cw * (col + 0.75f) / 4.5f;
                float cy = ch * (row + 0.7f) / 3.4f;
                g.fill(new java.awt.geom.Ellipse2D.Float(cx - d / 2, cy - d / 2, d, d));
            }
        }
    }

    private void unknown(Graphics2D g) {
        g.setColor(new Color(0x9AA3AF));
        g.fillRect(0, 0, w, h);
        g.setColor(Color.WHITE);
        g.setFont(g.getFont().deriveFont(Font.BOLD, Math.max(8f, h * 0.45f)));
        FontMetrics fm = g.getFontMetrics();
        String s = country.toUpperCase();
        g.drawString(s, (w - fm.stringWidth(s)) / 2f, (h - fm.getHeight()) / 2f + fm.getAscent());
    }
}
