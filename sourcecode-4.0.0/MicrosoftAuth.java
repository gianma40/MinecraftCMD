import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ArrayList;

/**
 * Login con account Microsoft per Minecraft Java Edition, con il "device code flow":
 * il launcher mostra un codice, l'utente lo inserisce su microsoft.com/link da qualunque browser
 * e il launcher (in attesa) riceve i token. Non servono segreti incorporati nel programma: serve
 * solo il Client ID di un'app registrata su Azure come "client pubblico".
 *
 * Catena: token Microsoft -&gt; Xbox Live -&gt; XSTS -&gt; token Minecraft -&gt; profilo.
 */
public final class MicrosoftAuth {

    public static final class Endpoints {
        public String deviceCode = "https://login.microsoftonline.com/consumers/oauth2/v2.0/devicecode";
        public String token = "https://login.microsoftonline.com/consumers/oauth2/v2.0/token";
        public String xboxAuth = "https://user.auth.xboxlive.com/user/authenticate";
        public String xsts = "https://xsts.auth.xboxlive.com/xsts/authorize";
        public String minecraftLogin = "https://api.minecraftservices.com/authentication/login_with_xbox";
        public String minecraftProfile = "https://api.minecraftservices.com/minecraft/profile";
    }

    public static final class DeviceCode {
        public String userCode, verificationUri, deviceCode;
        public int interval = 5, expiresIn = 900;
    }

    public static final class Session {
        public String name, uuid, accessToken, refreshToken;
    }

    public interface Cancel {
        boolean isCancelled();
    }

    private static final String SCOPE = "XboxLive.signin offline_access";

    private final String clientId;
    private final Endpoints ep;
    /** Pausa tra i tentativi di polling (sovrascrivibile nei test). */
    long pollSleepMs = -1;

    public MicrosoftAuth(String clientId) {
        this(clientId, new Endpoints());
    }

    public MicrosoftAuth(String clientId, Endpoints ep) {
        this.clientId = clientId;
        this.ep = ep;
    }

    // ================= 1) CODICE DISPOSITIVO =================

    public DeviceCode startDeviceLogin() throws IOException {
        Map<String, String> f = new LinkedHashMap<>();
        f.put("client_id", clientId);
        f.put("scope", SCOPE);
        Map<String, Object> r = MinimalJson.parseObject(HttpUtil.postForm(ep.deviceCode, f));
        DeviceCode dc = new DeviceCode();
        dc.userCode = MinimalJson.asString(r.get("user_code"));
        dc.verificationUri = MinimalJson.asString(r.get("verification_uri"));
        dc.deviceCode = MinimalJson.asString(r.get("device_code"));
        if (r.get("interval") instanceof Number) dc.interval = ((Number) r.get("interval")).intValue();
        if (r.get("expires_in") instanceof Number) dc.expiresIn = ((Number) r.get("expires_in")).intValue();
        if (dc.userCode == null || dc.deviceCode == null) throw new IOException("Risposta di Microsoft inattesa");
        return dc;
    }

    /** Attende che l'utente confermi il codice; poi completa tutta la catena fino alla sessione Minecraft. */
    public Session waitForLogin(DeviceCode dc, Cancel cancel) throws IOException, InterruptedException {
        long deadline = System.currentTimeMillis() + dc.expiresIn * 1000L;
        int interval = Math.max(1, dc.interval);
        while (System.currentTimeMillis() < deadline) {
            if (cancel != null && cancel.isCancelled()) throw new IOException("Accesso annullato");
            Thread.sleep(pollSleepMs >= 0 ? pollSleepMs : interval * 1000L);

            Map<String, String> f = new LinkedHashMap<>();
            f.put("grant_type", "urn:ietf:params:oauth:grant-type:device_code");
            f.put("client_id", clientId);
            f.put("device_code", dc.deviceCode);
            try {
                Map<String, Object> r = MinimalJson.parseObject(HttpUtil.postForm(ep.token, f));
                return completeChain(MinimalJson.asString(r.get("access_token")), MinimalJson.asString(r.get("refresh_token")));
            } catch (HttpUtil.HttpError e) {
                String err = errorCode(e.body);
                if ("authorization_pending".equals(err)) continue;
                if ("slow_down".equals(err)) { interval += 5; continue; }
                if ("authorization_declined".equals(err)) throw new IOException("Accesso rifiutato dall'utente");
                if ("expired_token".equals(err) || "bad_verification_code".equals(err)) {
                    throw new IOException("Il codice e' scaduto: riprova ad accedere");
                }
                throw new IOException("Errore Microsoft: " + (err != null ? err : e.getMessage()));
            }
        }
        throw new IOException("Il codice e' scaduto: riprova ad accedere");
    }

    // ================= 2) RINNOVO SILENZIOSO =================

    /** Con il refresh token salvato ottiene una sessione nuova (senza che l'utente faccia nulla). */
    public Session refresh(String refreshToken) throws IOException {
        Map<String, String> f = new LinkedHashMap<>();
        f.put("grant_type", "refresh_token");
        f.put("client_id", clientId);
        f.put("refresh_token", refreshToken);
        f.put("scope", SCOPE);
        try {
            Map<String, Object> r = MinimalJson.parseObject(HttpUtil.postForm(ep.token, f));
            String newRefresh = MinimalJson.asString(r.get("refresh_token"));
            return completeChain(MinimalJson.asString(r.get("access_token")), newRefresh != null ? newRefresh : refreshToken);
        } catch (HttpUtil.HttpError e) {
            if (e.code == 400 || e.code == 401) throw new IOException("La sessione e' scaduta: accedi di nuovo dal menu Account");
            throw e;
        }
    }

    // ================= 3) XBOX -> XSTS -> MINECRAFT =================

    private Session completeChain(String msAccessToken, String msRefreshToken) throws IOException {
        if (msAccessToken == null) throw new IOException("Microsoft non ha restituito un token di accesso");

        // Xbox Live
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("AuthMethod", "RPS");
        props.put("SiteName", "user.auth.xboxlive.com");
        props.put("RpsTicket", "d=" + msAccessToken);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("Properties", props);
        body.put("RelyingParty", "http://auth.xboxlive.com");
        body.put("TokenType", "JWT");
        Map<String, Object> xbl = MinimalJson.parseObject(HttpUtil.postJson(ep.xboxAuth, JsonOut.compact(body), null));
        String xblToken = MinimalJson.asString(xbl.get("Token"));
        String uhs = userHash(xbl);

        // XSTS
        Map<String, Object> xprops = new LinkedHashMap<>();
        xprops.put("SandboxId", "RETAIL");
        List<Object> tokens = new ArrayList<>();
        tokens.add(xblToken);
        xprops.put("UserTokens", tokens);
        Map<String, Object> xbody = new LinkedHashMap<>();
        xbody.put("Properties", xprops);
        xbody.put("RelyingParty", "rp://api.minecraftservices.com/");
        xbody.put("TokenType", "JWT");
        Map<String, Object> xsts;
        try {
            xsts = MinimalJson.parseObject(HttpUtil.postJson(ep.xsts, JsonOut.compact(xbody), null));
        } catch (HttpUtil.HttpError e) {
            throw new IOException(xstsMessage(e));
        }
        String xstsToken = MinimalJson.asString(xsts.get("Token"));

        // Minecraft
        Map<String, Object> mbody = new LinkedHashMap<>();
        mbody.put("identityToken", "XBL3.0 x=" + uhs + ";" + xstsToken);
        Map<String, Object> mc = MinimalJson.parseObject(HttpUtil.postJson(ep.minecraftLogin, JsonOut.compact(mbody), null));
        String mcToken = MinimalJson.asString(mc.get("access_token"));
        if (mcToken == null) throw new IOException("Minecraft non ha restituito un token");

        // Profilo (se manca, l'account non possiede Minecraft Java)
        Map<String, String> auth = new LinkedHashMap<>();
        auth.put("Authorization", "Bearer " + mcToken);
        Map<String, Object> profile;
        try {
            profile = MinimalJson.parseObject(HttpUtil.get(ep.minecraftProfile, auth));
        } catch (HttpUtil.HttpError e) {
            if (e.code == 404) throw new IOException("Questo account Microsoft non possiede Minecraft Java Edition");
            throw e;
        }

        Session s = new Session();
        s.name = MinimalJson.asString(profile.get("name"));
        s.uuid = MinimalJson.asString(profile.get("id"));
        s.accessToken = mcToken;
        s.refreshToken = msRefreshToken;
        if (s.name == null || s.uuid == null) throw new IOException("Profilo Minecraft incompleto");
        return s;
    }

    private static String userHash(Map<String, Object> xboxResponse) throws IOException {
        List<Object> xui = MinimalJson.asList(MinimalJson.asMap(xboxResponse.get("DisplayClaims")).get("xui"));
        if (xui.isEmpty()) throw new IOException("Risposta Xbox senza user hash");
        String uhs = MinimalJson.asString(MinimalJson.asMap(xui.get(0)).get("uhs"));
        if (uhs == null) throw new IOException("Risposta Xbox senza user hash");
        return uhs;
    }

    static String xstsMessage(HttpUtil.HttpError e) {
        String body = e.body == null ? "" : e.body;
        if (body.contains("2148916233")) return "Questo account Microsoft non ha un profilo Xbox: creane uno su xbox.com e riprova.";
        if (body.contains("2148916235")) return "Xbox Live non e' disponibile nel tuo Paese.";
        if (body.contains("2148916236") || body.contains("2148916237")) return "L'account richiede la verifica dell'eta' su xbox.com.";
        if (body.contains("2148916238")) return "Account di un minore: va aggiunto a una Famiglia Microsoft prima di poter giocare.";
        return "Errore Xbox Live (" + e.code + ")";
    }

    private static String errorCode(String body) {
        try {
            return MinimalJson.asString(MinimalJson.parseObject(body).get("error"));
        } catch (Exception e) {
            return null;
        }
    }
}
