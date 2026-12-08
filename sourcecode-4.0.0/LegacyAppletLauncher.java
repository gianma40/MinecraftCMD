import java.applet.Applet;
import java.applet.AppletStub;
import java.applet.AppletContext;
import java.awt.event.ComponentAdapter;
import java.awt.event.ComponentEvent;
import java.net.URL;
import java.util.HashMap;
import javax.swing.JFrame;

// ================= LAUNCHER APPLET (isolato) =================
// Tutto cio' che riferisce java.applet.Applet / AppletStub vive QUI,
// separato da MinecraftAppletWrapper. Il pacchetto java.applet e' stato
// rimosso dalle versioni recenti di Java (era deprecato dalla 9, rimosso
// del tutto nelle ultime release) - se questi riferimenti stessero nel
// bytecode di MinecraftAppletWrapper stesso, quella classe non potrebbe
// nemmeno essere VERIFICATA/CARICATA su un JDK moderno, anche per
// versioni di Minecraft (es. 1.21) che non useranno mai l'Applet.
//
// Questa classe viene caricata da MinecraftAppletWrapper SOLO via
// Class.forName(...), e SOLO dopo aver gia' verificato (sempre via
// reflection, senza mai nominare "Applet" nel proprio bytecode) che
// l'istanza e' davvero un Applet. Su Java moderno (dove non esiste
// java.applet) quel controllo fallisce prima, e questa classe non viene
// mai toccata: MinecraftAppletWrapper resta caricabile normalmente.
public class LegacyAppletLauncher {

    // Firma pensata per essere chiamata via reflection da
    // MinecraftAppletWrapper: (Object instance, int width, int height, boolean resizable, String username)
    public static void run(Object instanceObj, int width, int height, boolean resizable, String username) throws Exception {

        Applet applet = (Applet) instanceObj;

        applet.setStub(new FakeAppletStub(width, height, username));

        JFrame frame = new JFrame("Minecraft");
        frame.setSize(width, height);
        frame.setResizable(resizable);
        frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);

        frame.add(applet);

        if (resizable) {
            frame.addComponentListener(new ComponentAdapter() {
                @Override
                public void componentResized(ComponentEvent e) {
                    int newWidth = frame.getContentPane().getWidth();
                    int newHeight = frame.getContentPane().getHeight();
                    applet.setSize(newWidth, newHeight);
                    applet.resize(newWidth, newHeight);
                }
            });
        }

        frame.setVisible(true);

        try {
            Thread.sleep(200);
        } catch (Exception ignored) {}

        applet.init();
        applet.start();

        System.out.println("Applet started successfully");
    }

    static class FakeAppletStub implements AppletStub {

        private final HashMap<String, String> params = new HashMap<>();

        public FakeAppletStub(int width, int height, String username) {
            params.put("username", username != null ? username : "Player");
            params.put("sessionid", "0");
            params.put("server", "");
            params.put("port", "25565");
            params.put("stand-alone", "true");
            params.put("width", String.valueOf(width));
            params.put("height", String.valueOf(height));
        }

        @Override
        public String getParameter(String name) {
            return params.get(name);
        }

        @Override
        public boolean isActive() {
            return true;
        }

        @Override
        public URL getDocumentBase() {
            try {
                return new URL("http://localhost/");
            } catch (Exception e) {
                return null;
            }
        }

        @Override
        public URL getCodeBase() {
            try {
                return new URL("http://localhost/");
            } catch (Exception e) {
                return null;
            }
        }

        @Override
        public AppletContext getAppletContext() {
            return null;
        }

        @Override
        public void appletResize(int width, int height) {}
    }
}
