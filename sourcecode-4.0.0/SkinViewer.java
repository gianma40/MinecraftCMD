import javax.swing.JComponent;
import javax.swing.Timer;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.awt.image.RescaleOp;
import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Anteprima 3D di una skin, che ruota da sola (trascinando col mouse si gira a mano).
 * Niente OpenGL: ogni faccia dei box del personaggio viene proiettata e disegnata con una
 * trasformazione affine della sua porzione di texture (rendering "painter's algorithm").
 *
 * Gestisce skin 64x64 e 64x32 (convertita come fa il gioco), modello classico e slim
 * (rilevato dalle braccia), e i livelli esterni (cappello, giacca, maniche, pantaloni).
 */
public final class SkinViewer extends JComponent {

    private BufferedImage skin;     // sempre 64x64
    private boolean slim;
    private double angle = Math.toRadians(-35);
    private static final double TILT = Math.toRadians(14);
    private final Timer timer;
    private boolean dragging;
    private int lastX;

    public SkinViewer() {
        // Il minimo = il preferito: se il layout della finestra e' stretto, Swing usa le dimensioni
        // MINIME dei componenti, e senza questo il visualizzatore si ridurrebbe a pochi pixel.
        setPreferredSize(new Dimension(130, 180));
        setMinimumSize(new Dimension(130, 180));
        setOpaque(false);

        timer = new Timer(40, e -> {
            if (!dragging) {
                angle += 0.05;
                repaint();
            }
        });

        MouseAdapter mouse = new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) { dragging = true; lastX = e.getX(); }
            @Override public void mouseReleased(MouseEvent e) { dragging = false; }
            @Override public void mouseDragged(MouseEvent e) {
                angle += (e.getX() - lastX) * 0.03;
                lastX = e.getX();
                repaint();
            }
        };
        addMouseListener(mouse);
        addMouseMotionListener(mouse);
    }

    @Override public void addNotify() {
        super.addNotify();
        if (skin != null) timer.start();
    }

    @Override public void removeNotify() {
        timer.stop();
        super.removeNotify();
    }

    /** Imposta la skin da mostrare (null = nessuna). */
    public void setSkin(File file) {
        skin = null;
        timer.stop();
        if (file != null) {
            try {
                BufferedImage raw = javax.imageio.ImageIO.read(file);
                if (raw != null) {
                    skin = SkinManager.toModernFormat(raw);
                    slim = SkinManager.isSlim(skin);
                    if (isDisplayable()) timer.start();
                }
            } catch (Exception ignored) {
                skin = null;
            }
        }
        repaint();
    }

    public boolean isSlimModel() { return slim; }

    // ---- geometria ----

    private static final class Face {
        final double[] sx = new double[4];
        final double[] sy = new double[4];
        double depth;
        BufferedImage tex;
    }

    @Override
    protected void paintComponent(Graphics g0) {
        Graphics2D g = (Graphics2D) g0.create();
        try {
            // sfondo leggero con bordo, cosi' l'area si legge come "riquadro anteprima"
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setColor(new java.awt.Color(0, 0, 0, 14));
            g.fillRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 12, 12);
            g.setColor(new java.awt.Color(0, 0, 0, 45));
            g.drawRoundRect(0, 0, getWidth() - 1, getHeight() - 1, 12, 12);
            if (skin == null) return;
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);

            List<Face> faces = new ArrayList<>();
            int arm = slim ? 3 : 4;

            // base: u,v dalla struttura standard della skin 64x64
            box(faces, -4, 24, -4, 8, 8, 8, 0, 0, 0);              // testa
            box(faces, -4, 12, -2, 8, 12, 4, 16, 16, 0);           // corpo
            box(faces, -4 - arm, 12, -2, arm, 12, 4, 40, 16, 0);   // braccio destro (a sinistra per chi guarda)
            box(faces, 4, 12, -2, arm, 12, 4, 32, 48, 0);          // braccio sinistro
            box(faces, -4, 0, -2, 4, 12, 4, 0, 16, 0);             // gamba destra
            box(faces, 0, 0, -2, 4, 12, 4, 16, 48, 0);             // gamba sinistra
            // livello esterno (leggermente piu' grande)
            box(faces, -4, 24, -4, 8, 8, 8, 32, 0, 0.5);           // cappello
            box(faces, -4, 12, -2, 8, 12, 4, 16, 32, 0.25);        // giacca
            box(faces, -4 - arm, 12, -2, arm, 12, 4, 40, 32, 0.25);// manica destra
            box(faces, 4, 12, -2, arm, 12, 4, 48, 48, 0.25);       // manica sinistra
            box(faces, -4, 0, -2, 4, 12, 4, 0, 32, 0.25);          // pantalone destro
            box(faces, 0, 0, -2, 4, 12, 4, 0, 48, 0.25);           // pantalone sinistro

            faces.sort(Comparator.comparingDouble(f -> f.depth));   // dal piu' lontano al piu' vicino

            double scale = Math.min(getHeight() / 37.0, getWidth() / 22.0);
            double cx = getWidth() / 2.0;
            double cy = getHeight() / 2.0;   // il modello e' gia' centrato in verticale (vedi add())
            for (Face f : faces) {
                drawFace(g, f, scale, cx, cy);
            }
        } finally {
            g.dispose();
        }
    }

    private void drawFace(Graphics2D g, Face f, double scale, double cx, double cy) {
        double x0 = cx + f.sx[0] * scale, y0 = cy - f.sy[0] * scale;   // in alto a sinistra
        double x1 = cx + f.sx[1] * scale, y1 = cy - f.sy[1] * scale;   // in alto a destra
        double x3 = cx + f.sx[3] * scale, y3 = cy - f.sy[3] * scale;   // in basso a sinistra
        int w = f.tex.getWidth(), h = f.tex.getHeight();
        AffineTransform at = new AffineTransform(
                (x1 - x0) / w, (y1 - y0) / w,
                (x3 - x0) / h, (y3 - y0) / h,
                x0, y0);
        g.drawImage(f.tex, at, null);
    }

    /** Aggiunge le facce visibili di un parallelepipedo. (x,y,z) = angolo minimo, y verso l'alto. */
    private void box(List<Face> out, double x, double y, double z, int w, int h, int d,
                     int u, int v, double inflate) {
        double x0 = x - inflate, x1 = x + w + inflate;
        double y0 = y - inflate, y1 = y + h + inflate;
        double z0 = z - inflate, z1 = z + d + inflate;

        // faccia: angoli (alto-sx, alto-dx, basso-dx, basso-sx) visti da fuori, normale, regione texture
        // fronte (+z)
        add(out, new double[][]{{x0, y1, z1}, {x1, y1, z1}, {x1, y0, z1}, {x0, y0, z1}},
                0, 0, 1, u + d, v + d, w, h, 1.0);
        // retro (-z)
        add(out, new double[][]{{x1, y1, z0}, {x0, y1, z0}, {x0, y0, z0}, {x1, y0, z0}},
                0, 0, -1, u + d + w + d, v + d, w, h, 0.8);
        // lato -x (destra del personaggio)
        add(out, new double[][]{{x0, y1, z0}, {x0, y1, z1}, {x0, y0, z1}, {x0, y0, z0}},
                -1, 0, 0, u, v + d, d, h, 0.7);
        // lato +x (sinistra del personaggio)
        add(out, new double[][]{{x1, y1, z1}, {x1, y1, z0}, {x1, y0, z0}, {x1, y0, z1}},
                1, 0, 0, u + d + w, v + d, d, h, 0.7);
        // sopra
        add(out, new double[][]{{x0, y1, z0}, {x1, y1, z0}, {x1, y1, z1}, {x0, y1, z1}},
                0, 1, 0, u + d, v, w, d, 1.15);
        // sotto
        add(out, new double[][]{{x0, y0, z1}, {x1, y0, z1}, {x1, y0, z0}, {x0, y0, z0}},
                0, -1, 0, u + d + w, v, w, d, 0.55);
    }

    private void add(List<Face> out, double[][] corners, double nx, double ny, double nz,
                     int tu, int tv, int tw, int th, double shade) {
        double cosA = Math.cos(angle), sinA = Math.sin(angle);
        double cosT = Math.cos(TILT), sinT = Math.sin(TILT);

        // normale ruotata (prima attorno a y, poi inclinazione attorno a x)
        double rnx = nx * cosA + nz * sinA;
        double rnz = -nx * sinA + nz * cosA;
        double nzz = ny * sinT + rnz * cosT;
        if (nzz <= 0) return;   // faccia rivolta dall'altra parte: non si vede

        Face f = new Face();
        double depth = 0;
        for (int i = 0; i < 4; i++) {
            double px = corners[i][0], py = corners[i][1] - 16, pz = corners[i][2];
            double rx = px * cosA + pz * sinA;
            double rz = -px * sinA + pz * cosA;
            double ry = py * cosT - rz * sinT;
            double rz2 = py * sinT + rz * cosT;
            f.sx[i] = rx;
            f.sy[i] = ry;
            depth += rz2;
        }
        f.depth = depth / 4;

        BufferedImage sub = skin.getSubimage(tu, tv, tw, th);
        if (shade != 1.0) {
            float s = (float) shade;
            sub = new RescaleOp(new float[]{s, s, s, 1f}, new float[]{0, 0, 0, 0}, null)
                    .filter(copy(sub), null);
        }
        f.tex = sub;
        out.add(f);
    }

    private static BufferedImage copy(BufferedImage src) {
        BufferedImage c = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = c.createGraphics();
        g.drawImage(src, 0, 0, null);
        g.dispose();
        return c;
    }
}
