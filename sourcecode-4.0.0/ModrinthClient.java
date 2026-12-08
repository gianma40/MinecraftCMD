import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Client dell'API pubblica di Modrinth (v2, nessuna chiave richiesta). */
public final class ModrinthClient {

    public static final String DEFAULT_API = "https://api.modrinth.com/v2";

    public static final class Hit {
        public String projectId, slug, title, description, author, projectType;
        public long downloads;
    }

    public static final class FileInfo {
        public String url, filename, sha1, sha512;
        public boolean primary;
        public long size;
    }

    public static final class Dep {
        public String projectId, versionId, type;
    }

    public static final class VersionInfo {
        public String id, projectId, name, versionNumber, versionType, datePublished;
        public final List<FileInfo> files = new ArrayList<>();
        public final List<Dep> deps = new ArrayList<>();

        /** Il file principale (quello marcato primary, altrimenti il primo). */
        public FileInfo primaryFile() {
            for (FileInfo f : files) if (f.primary) return f;
            return files.isEmpty() ? null : files.get(0);
        }
    }

    private final String api;

    public ModrinthClient() {
        this(DEFAULT_API);
    }

    public ModrinthClient(String api) {
        this.api = api;
    }

    // ---- ricerca ----

    /**
     * projectType: mod, resourcepack, shader. loaders (alternativi tra loro, es. quilt o fabric) e
     * gameVersion possono essere null.
     */
    public List<Hit> search(String query, String projectType, List<String> loaders, String gameVersion, int limit)
            throws IOException {
        List<String> facets = new ArrayList<>();
        facets.add("[\"project_type:" + projectType + "\"]");
        if (loaders != null && !loaders.isEmpty() && projectType.equals("mod")) {
            List<String> alternatives = new ArrayList<>();
            for (String l : loaders) alternatives.add("\"categories:" + l + "\"");
            facets.add("[" + String.join(",", alternatives) + "]");
        }
        if (gameVersion != null) facets.add("[\"versions:" + gameVersion + "\"]");
        String url = api + "/search?query=" + HttpUtil.encode(query)
                + "&facets=" + HttpUtil.encode("[" + String.join(",", facets) + "]")
                + "&limit=" + limit;
        Map<String, Object> root = MinimalJson.parseObject(HttpUtil.get(url));
        List<Hit> out = new ArrayList<>();
        for (Object o : MinimalJson.asList(root.get("hits"))) {
            Map<String, Object> m = MinimalJson.asMap(o);
            Hit h = new Hit();
            h.projectId = MinimalJson.asString(m.get("project_id"));
            h.slug = MinimalJson.asString(m.get("slug"));
            h.title = MinimalJson.asString(m.get("title"));
            h.description = MinimalJson.asString(m.get("description"));
            h.author = MinimalJson.asString(m.get("author"));
            h.projectType = MinimalJson.asString(m.get("project_type"));
            h.downloads = m.get("downloads") instanceof Number ? ((Number) m.get("downloads")).longValue() : 0;
            if (h.projectId != null) out.add(h);
        }
        return out;
    }

    // ---- versioni ----

    /** Versioni compatibili di un progetto (dalla piu' recente). loaders/gameVersions possono essere null. */
    public List<VersionInfo> versions(String projectId, List<String> loaders, List<String> gameVersions)
            throws IOException {
        StringBuilder url = new StringBuilder(api + "/project/" + HttpUtil.encode(projectId) + "/version");
        char sep = '?';
        if (loaders != null && !loaders.isEmpty()) {
            url.append(sep).append("loaders=").append(HttpUtil.encode(JsonOut.compact(loaders)));
            sep = '&';
        }
        if (gameVersions != null && !gameVersions.isEmpty()) {
            url.append(sep).append("game_versions=").append(HttpUtil.encode(JsonOut.compact(gameVersions)));
        }
        return parseVersionArray(HttpUtil.get(url.toString()));
    }

    public VersionInfo version(String versionId) throws IOException {
        return parseVersion(MinimalJson.parseObject(HttpUtil.get(api + "/version/" + HttpUtil.encode(versionId))));
    }

    public String projectTitle(String projectId) throws IOException {
        Map<String, Object> m = MinimalJson.parseObject(HttpUtil.get(api + "/project/" + HttpUtil.encode(projectId)));
        String t = MinimalJson.asString(m.get("title"));
        return t == null ? projectId : t;
    }

    /** Scelta della versione da installare: la prima "release", altrimenti la prima in elenco. */
    public static VersionInfo pickBest(List<VersionInfo> versions) {
        for (VersionInfo v : versions) if ("release".equals(v.versionType) && v.primaryFile() != null) return v;
        for (VersionInfo v : versions) if (v.primaryFile() != null) return v;
        return null;
    }

    // ---- ricerca per hash (aggiornamenti) ----

    /** hash sha1 -> versione attualmente installata (solo per i file che Modrinth conosce). */
    public Map<String, VersionInfo> versionsByHashes(List<String> sha1s) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("hashes", sha1s);
        body.put("algorithm", "sha1");
        return parseHashMap(HttpUtil.postJson(api + "/version_files", JsonOut.compact(body), null));
    }

    /** hash sha1 -> ultima versione compatibile con loader e versione di gioco indicati. */
    public Map<String, VersionInfo> latestForHashes(List<String> sha1s, List<String> loaders,
                                                    List<String> gameVersions) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("hashes", sha1s);
        body.put("algorithm", "sha1");
        body.put("loaders", loaders);
        body.put("game_versions", gameVersions);
        return parseHashMap(HttpUtil.postJson(api + "/version_files/update", JsonOut.compact(body), null));
    }

    // ---- parsing ----

    private static Map<String, VersionInfo> parseHashMap(String json) {
        Map<String, VersionInfo> out = new HashMap<>();
        for (Map.Entry<String, Object> e : MinimalJson.parseObject(json).entrySet()) {
            out.put(e.getKey().toLowerCase(), parseVersion(MinimalJson.asMap(e.getValue())));
        }
        return out;
    }

    private static List<VersionInfo> parseVersionArray(String json) {
        List<VersionInfo> out = new ArrayList<>();
        for (Object o : MinimalJson.asList(MinimalJson.parseObject("{\"x\":" + json + "}").get("x"))) {
            out.add(parseVersion(MinimalJson.asMap(o)));
        }
        return out;
    }

    static VersionInfo parseVersion(Map<String, Object> m) {
        VersionInfo v = new VersionInfo();
        v.id = MinimalJson.asString(m.get("id"));
        v.projectId = MinimalJson.asString(m.get("project_id"));
        v.name = MinimalJson.asString(m.get("name"));
        v.versionNumber = MinimalJson.asString(m.get("version_number"));
        v.versionType = MinimalJson.asString(m.get("version_type"));
        v.datePublished = MinimalJson.asString(m.get("date_published"));
        for (Object fo : MinimalJson.asList(m.get("files"))) {
            Map<String, Object> fm = MinimalJson.asMap(fo);
            FileInfo f = new FileInfo();
            f.url = MinimalJson.asString(fm.get("url"));
            f.filename = MinimalJson.asString(fm.get("filename"));
            Map<String, Object> hashes = MinimalJson.asMap(fm.get("hashes"));
            f.sha1 = MinimalJson.asString(hashes.get("sha1"));
            f.sha512 = MinimalJson.asString(hashes.get("sha512"));
            f.primary = Boolean.TRUE.equals(fm.get("primary"));
            f.size = fm.get("size") instanceof Number ? ((Number) fm.get("size")).longValue() : 0;
            if (f.url != null && f.filename != null) v.files.add(f);
        }
        for (Object d : MinimalJson.asList(m.get("dependencies"))) {
            Map<String, Object> dm = MinimalJson.asMap(d);
            Dep dep = new Dep();
            dep.projectId = MinimalJson.asString(dm.get("project_id"));
            dep.versionId = MinimalJson.asString(dm.get("version_id"));
            dep.type = MinimalJson.asString(dm.get("dependency_type"));
            v.deps.add(dep);
        }
        return v;
    }
}
