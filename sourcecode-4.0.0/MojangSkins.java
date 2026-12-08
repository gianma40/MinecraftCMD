import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Map;

/** Scarica la skin di un account premium a partire dal nome (API pubbliche di Mojang). */
public final class MojangSkins {

    public static final class Skin {
        public String name, uuid, url;
        public boolean slim;
    }

    private final String profilesApi;
    private final String sessionApi;

    public MojangSkins() {
        this("https://api.mojang.com/users/profiles/minecraft/", "https://sessionserver.mojang.com/session/minecraft/profile/");
    }

    /** Costruttore con URL di base personalizzabili (per i test). */
    public MojangSkins(String profilesApi, String sessionApi) {
        this.profilesApi = profilesApi;
        this.sessionApi = sessionApi;
    }

    public Skin lookup(String name) throws IOException {
        if (!name.matches("[A-Za-z0-9_]{1,16}")) throw new IOException("Nome non valido: " + name);

        String body;
        try {
            body = HttpUtil.get(profilesApi + HttpUtil.encode(name));
        } catch (HttpUtil.HttpError e) {
            if (e.code == 404 || e.code == 204) throw new IOException("Nessun account premium chiamato \"" + name + "\"");
            if (e.code == 429) throw new IOException("Troppe richieste a Mojang: riprova tra un minuto");
            throw e;
        }
        if (body.trim().isEmpty()) throw new IOException("Nessun account premium chiamato \"" + name + "\"");
        Map<String, Object> profile = MinimalJson.parseObject(body);
        String id = MinimalJson.asString(profile.get("id"));
        if (id == null) throw new IOException("Risposta di Mojang inattesa");

        Map<String, Object> session;
        try {
            session = MinimalJson.parseObject(HttpUtil.get(sessionApi + id));
        } catch (HttpUtil.HttpError e) {
            if (e.code == 429) throw new IOException("Troppe richieste a Mojang: riprova tra un minuto");
            throw e;
        }
        Skin skin = new Skin();
        skin.name = MinimalJson.asString(session.get("name"));
        if (skin.name == null) skin.name = name;
        skin.uuid = id;

        for (Object p : MinimalJson.asList(session.get("properties"))) {
            Map<String, Object> prop = MinimalJson.asMap(p);
            if (!"textures".equals(MinimalJson.asString(prop.get("name")))) continue;
            String decoded = new String(Base64.getDecoder().decode(MinimalJson.asString(prop.get("value"))),
                    StandardCharsets.UTF_8);
            Map<String, Object> skinObj = MinimalJson.asMap(
                    MinimalJson.asMap(MinimalJson.parseObject(decoded).get("textures")).get("SKIN"));
            skin.url = MinimalJson.asString(skinObj.get("url"));
            skin.slim = "slim".equals(MinimalJson.asString(MinimalJson.asMap(skinObj.get("metadata")).get("model")));
        }
        if (skin.url == null) throw new IOException("L'account \"" + skin.name + "\" usa la skin di default");
        return skin;
    }

    /** Scarica la skin in skinsDir/&lt;Nome&gt;.png e ritorna il file. */
    public File download(String name, File skinsDir) throws IOException {
        Skin skin = lookup(name);
        // Le texture vengono solo dai server Mojang: non scarichiamo da URL arbitrari.
        if (!skin.url.startsWith("https://textures.minecraft.net/") && !skin.url.startsWith("http://textures.minecraft.net/")
                && !allowAnyHost) {
            throw new IOException("URL della skin non attendibile: " + skin.url);
        }
        File target = new File(skinsDir, SafeFiles.safeName(skin.name) + ".png");
        HttpUtil.download(skin.url, target, null, null);
        return target;
    }

    /** Solo per i test (il server finto non e' textures.minecraft.net). */
    boolean allowAnyHost = false;
}
