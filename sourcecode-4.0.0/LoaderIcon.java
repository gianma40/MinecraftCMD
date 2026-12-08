import javax.swing.Icon;
import javax.swing.ImageIcon;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.HashMap;
import java.util.Map;

/**
 * Icone dei mod loader.
 *
 * Se esiste un PNG  loader-icons/&lt;nome&gt;.png  (forge, neoforge, fabric, quilt, vanilla)
 * nella cartella del launcher, viene usato quello (cosi' puoi mettere i loghi ufficiali).
 * Altrimenti si disegna un'icona semplificata con i colori del loader: NON sono i loghi
 * ufficiali ma delle approssimazioni vettoriali, che scalano a qualsiasi dimensione.
 */
public final class LoaderIcon implements Icon {

    private static final Map<String, Icon> CACHE = new HashMap<>();
    private static File iconsDir = new File("loader-icons");

    /** Cartella dove cercare i PNG (default: ./loader-icons accanto al launcher). */
    public static void setIconsDir(File dir) {
        iconsDir = dir;
        CACHE.clear();
    }

    public static Icon of(ModLoaderKind kind, int size) {
        String key = kind.name() + size;
        Icon cached = CACHE.get(key);
        if (cached != null) return cached;

        Icon icon = null;
        File png = new File(iconsDir, kind.name().toLowerCase() + ".png");
        if (png.isFile()) {
            try {
                BufferedImage img = javax.imageio.ImageIO.read(png);
                if (img != null) {
                    icon = new ImageIcon(img.getScaledInstance(size, size, java.awt.Image.SCALE_SMOOTH));
                }
            } catch (Exception ignored) {
                // PNG illeggibile: si ricade sul disegno vettoriale
            }
        }
        if (icon == null) icon = new LoaderIcon(kind, size);
        CACHE.put(key, icon);
        return icon;
    }

    private final ModLoaderKind kind;
    private final int size;

    private LoaderIcon(ModLoaderKind kind, int size) {
        this.kind = kind;
        this.size = size;
    }

    @Override public int getIconWidth() { return size; }
    @Override public int getIconHeight() { return size; }

    @Override
    public void paintIcon(Component c, Graphics g0, int x, int y) {
        Graphics2D g = (Graphics2D) g0.create();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g.translate(x, y);
            double s = size / 100.0;
            g.scale(s, s);   // da qui si disegna su una griglia 100x100

            switch (kind) {
                case FORGE:    drawForge(g); break;
                case NEOFORGE: drawNeoForge(g); break;
                case FABRIC:   drawFabric(g); break;
                case QUILT:    drawQuilt(g); break;
                case VANILLA:  drawVanilla(g); break;
                default:       drawOther(g); break;
            }
        } finally {
            g.dispose();
        }
    }

    private static void badge(Graphics2D g, Color top, Color bottom) {
        g.setPaint(new java.awt.GradientPaint(0, 0, top, 0, 100, bottom));
        g.fill(new RoundRectangle2D.Double(2, 2, 96, 96, 24, 24));
    }

    /** Incudine su fondo scuro con filo arancione. */
    private static void drawForge(Graphics2D g) {
        badge(g, new Color(0x2B2D3A), new Color(0x171822));
        Path2D anvil = new Path2D.Double();
        anvil.moveTo(16, 34);
        anvil.lineTo(84, 34);
        anvil.curveTo(84, 48, 70, 52, 60, 54);   // punta e fianco destro
        anvil.lineTo(60, 62);
        anvil.lineTo(72, 72);
        anvil.lineTo(72, 80);
        anvil.lineTo(28, 80);
        anvil.lineTo(28, 72);
        anvil.lineTo(40, 62);
        anvil.lineTo(40, 54);
        anvil.curveTo(26, 52, 16, 46, 16, 34);
        anvil.closePath();
        g.setColor(new Color(0xE9E9EE));
        g.fill(anvil);
        g.setColor(new Color(0xF2681C));          // faccia superiore "calda"
        g.fillRect(16, 34, 68, 6);
    }

    /** Muso di volpe arancione (NeoForge) su fondo scuro. */
    private static void drawNeoForge(Graphics2D g) {
        badge(g, new Color(0x3A2A1E), new Color(0x1E140D));
        Path2D head = new Path2D.Double();
        head.moveTo(18, 22);
        head.lineTo(38, 38);
        head.lineTo(62, 38);
        head.lineTo(82, 22);
        head.lineTo(84, 52);
        head.lineTo(50, 82);
        head.lineTo(16, 52);
        head.closePath();
        g.setColor(new Color(0xF28A1E));
        g.fill(head);
        Path2D muzzle = new Path2D.Double();
        muzzle.moveTo(34, 52);
        muzzle.lineTo(66, 52);
        muzzle.lineTo(50, 78);
        muzzle.closePath();
        g.setColor(new Color(0xFFF1DC));
        g.fill(muzzle);
        g.setColor(new Color(0x1E140D));
        g.fillOval(34, 42, 8, 8);
        g.fillOval(58, 42, 8, 8);
        g.fillOval(46, 70, 8, 6);
    }

    /** Stoffa beige con cucitura (Fabric). */
    private static void drawFabric(Graphics2D g) {
        badge(g, new Color(0xE6DAB9), new Color(0xC9B98F));
        g.setColor(new Color(0x4A4130));
        g.setStroke(new BasicStroke(9, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        Path2D f = new Path2D.Double();
        f.moveTo(66, 26);
        f.lineTo(40, 26);
        f.lineTo(40, 76);
        g.draw(f);
        g.draw(new java.awt.geom.Line2D.Double(40, 50, 60, 50));
        // cucitura tratteggiata
        g.setStroke(new BasicStroke(3, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND, 1f, new float[]{5f, 6f}, 0f));
        g.draw(new RoundRectangle2D.Double(12, 12, 76, 76, 14, 14));
    }

    /** Patchwork 2x2 (Quilt). */
    private static void drawQuilt(Graphics2D g) {
        badge(g, new Color(0x3B2A63), new Color(0x241940));
        Color[] cols = {new Color(0x8C5BE0), new Color(0x4FA3E0), new Color(0xE05BA3), new Color(0x7BD389)};
        int i = 0;
        for (int row = 0; row < 2; row++) {
            for (int col = 0; col < 2; col++) {
                g.setColor(cols[i++]);
                g.fill(new RoundRectangle2D.Double(18 + col * 33, 18 + row * 33, 30, 30, 8, 8));
            }
        }
    }

    /** Blocco di terra con erba (vanilla). */
    private static void drawVanilla(Graphics2D g) {
        g.setColor(new Color(0x7A5230));
        g.fill(new RoundRectangle2D.Double(6, 6, 88, 88, 16, 16));
        g.setColor(new Color(0x5DAA3A));
        g.fill(new RoundRectangle2D.Double(6, 6, 88, 30, 16, 16));
        g.fillRect(6, 22, 88, 14);
        g.setColor(new Color(0x5A3C22));
        g.fillRect(24, 52, 12, 12);
        g.fillRect(58, 66, 14, 12);
        g.fillRect(44, 44, 10, 10);
    }

    private static void drawOther(Graphics2D g) {
        badge(g, new Color(0x777777), new Color(0x555555));
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(8, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.drawArc(30, 24, 40, 36, 150, 240);
        g.fillOval(46, 70, 9, 9);
    }
}
