import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;

public class MinecraftAppletWrapper {

    public static void main(String[] args) {

        String gameDir = System.getProperty("user.dir");
        String binDir = gameDir + java.io.File.separator + "bin";

        if (System.getProperty("java.library.path") == null) {
            System.setProperty("java.library.path", binDir);
        }
        if (System.getProperty("org.lwjgl.librarypath") == null) {
            System.setProperty("org.lwjgl.librarypath", binDir);
        }
        System.setProperty("sun.arch.data.model", "32");

        int width = parseIntSafe(System.getProperty("mc.width"), 854);
        int height = parseIntSafe(System.getProperty("mc.height"), 480);
        boolean resizable = Boolean.parseBoolean(System.getProperty("mc.resizable", "false"));
        String username = System.getProperty("mc.username", "Player");

        String[] candidates = {
                // Fabric: SEMPRE primo, perche' il suo main non e' un applet
                // e ha bisogno del suo main(String[]) per fare il launch.
                "net.fabricmc.loader.impl.launch.knot.KnotClient",
                // Vanilla moderno (1.6+)
                "net.minecraft.client.main.Main",
                // Vanilla pre-1.6 (applet)
                "net.minecraft.client.MinecraftApplet",
                "MinecraftApplet",
                "net.minecraft.client.Minecraft",
                "com.mojang.minecraft.MinecraftApplet"
        };

        Class<?> clazz = null;
        String chosen = null;

        for (String c : candidates) {
            try {
                clazz = Class.forName(c);
                chosen = c;
                System.out.println("Found entry: " + c);
                break;
            } catch (Throwable t) {
                System.out.println("Entry not found: " + c + "  (" + t.getClass().getSimpleName()
                        + (t.getMessage() != null ? ": " + t.getMessage() : "") + ")");
            }
        }

        if (clazz == null) {
            System.out.println("No Minecraft class found");
            System.out.println("--- DEBUG ---");
            System.out.println("java.class.path = " + System.getProperty("java.class.path"));
            System.out.println("--- FINE DEBUG ---");
            return;
        }

        try {
            // Argomenti standard del gioco (servono sia a Fabric sia al main vanilla).
            // uuid / token / tipo utente: quelli dell'account Microsoft se il launcher li passa,
            // altrimenti i valori "offline" di sempre.
            String versionName = System.getProperty("mc.versionName", "unknown");
            String assetsDir = System.getProperty("mc.assetsDir", gameDir + java.io.File.separator + "assets");
            String assetIndex = System.getProperty("mc.assetIndex", versionName);
            String uuid = System.getProperty("mc.uuid", "00000000-0000-0000-0000-000000000000");
            String accessToken = System.getProperty("mc.accessToken", "0");
            String userType = System.getProperty("mc.userType", "legacy");

            String[] mainArgs = {
                    "--username", username,
                    "--version", versionName,
                    "--gameDir", gameDir,
                    "--assetsDir", assetsDir,
                    "--assetIndex", assetIndex,
                    "--uuid", uuid,
                    "--accessToken", accessToken,
                    "--userType", userType,
                    "--userProperties", "{}"
            };

            // Fabric (KnotClient) ha un main(String[]) che fa tutto da solo:
            // non e' un applet, non serve istanziarlo. Gli argomenti li inoltra al gioco
            // (cosi' nome utente e account valgono anche con Fabric).
            if (chosen.equals("net.fabricmc.loader.impl.launch.knot.KnotClient")) {
                new java.io.File(assetsDir).mkdirs();
                Method main = clazz.getMethod("main", String[].class);
                main.invoke(null, (Object) mainArgs);
                return;
            }

            Object instance = clazz.getDeclaredConstructor().newInstance();

            boolean isApplet = isInstanceOfClassNamed(clazz, "java.applet.Applet");

            if (isApplet) {
                Class<?> launcherClass = Class.forName("LegacyAppletLauncher");
                Method run = launcherClass.getMethod("run", Object.class, int.class, int.class, boolean.class, String.class);
                run.invoke(null, instance, width, height, resizable, username);
            } else {
                new java.io.File(assetsDir).mkdirs();

                new java.io.File(gameDir, "logs").mkdirs();
                new java.io.File(gameDir, "saves").mkdirs();
                new java.io.File(gameDir, "crash-reports").mkdirs();
                new java.io.File(gameDir, "resourcepacks").mkdirs();
                new java.io.File(gameDir, "screenshots").mkdirs();

                Method main = clazz.getMethod("main", String[].class);
                main.invoke(null, (Object) mainArgs);
            }

        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    private static int parseIntSafe(String value, int fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static boolean isInstanceOfClassNamed(Class<?> clazz, String className) {
        try {
            Class<?> target = Class.forName(className);
            return target.isAssignableFrom(clazz);
        } catch (ClassNotFoundException e) {
            return false;
        }
    }
}