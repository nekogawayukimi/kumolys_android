package app.kumolys.cloud;

import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * API de Kumolys (/api/v1) appelée par l'app elle-même, avec le jeton d'appareil
 * (`Authorization: Bearer kmd_…`, jamais de cookie) : notifications, Fichiers, envois.
 */
final class Api {
    static final String PREFIX = "/api/v1";
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final MediaType BYTES = MediaType.get("application/octet-stream");

    static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .followRedirects(false)
            .build();

    /** Erreur de l'API : code HTTP (0 = réseau) et code Kumolys (« not_found »…). */
    static final class Failure extends IOException {
        final int status;
        final String code;

        Failure(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
    }

    final String origin;
    private final String token;
    private String cookie;

    Api(String origin, String token) {
        this.origin = origin;
        this.token = token;
    }

    /** Session de la WebView, quand l'appareil n'a pas encore de jeton (lecture seule). */
    Api withCookie(String cookie) {
        this.cookie = cookie;
        return this;
    }

    private Request.Builder req(String path) {
        Request.Builder b = new Request.Builder().url(origin + PREFIX + path)
                .header("User-Agent", Platform.userAgent());
        if (token != null) b.header("Authorization", "Bearer " + token);
        else if (cookie != null) b.header("Cookie", cookie);
        return b;
    }

    private static String q(String s) {
        return Uri.encode(s);
    }

    private String call(Request r) throws IOException {
        try (Response res = HTTP.newCall(r).execute()) {
            ResponseBody body = res.body();
            String text = body == null ? "" : body.string();
            if (!res.isSuccessful()) {
                String code = "http_" + res.code();
                String msg = text;
                try {
                    JSONObject e = new JSONObject(text);
                    JSONObject err = e.optJSONObject("error");
                    code = err != null ? err.optString("code", code) : e.optString("code", code);
                    msg = err != null ? err.optString("message", msg) : e.optString("message", msg);
                } catch (JSONException ignored) {
                    // corps non JSON
                }
                throw new Failure(res.code(), code, msg);
            }
            return text;
        }
    }

    JSONObject getJson(String path) throws IOException, JSONException {
        return new JSONObject(call(req(path).get().build()));
    }

    String post(String path, JSONObject body) throws IOException {
        return call(req(path).post(RequestBody.create(body.toString(), JSON)).build());
    }

    // ---- serveur

    /** Vérifie qu'une adresse est bien un Kumolys : version, ou exception. */
    static String health(String origin) throws IOException, JSONException {
        JSONObject o = new Api(origin, null).getJson("/health");
        if (!"ok".equals(o.optString("status"))) throw new Failure(0, "not_kumolys", "");
        return o.optString("version", "");
    }

    void revokeSelf() throws IOException {
        call(req("/devices/current").delete().build());
    }

    // ---- notifications

    JSONArray unreadNotifications() throws IOException, JSONException {
        return getJson("/notifications?unread=1&limit=30").optJSONArray("items");
    }

    void markRead(long id) throws IOException, JSONException {
        post("/notifications/read", new JSONObject().put("ids", new JSONArray().put(id)));
    }

    // ---- Fichiers

    JSONArray spaces() throws IOException, JSONException {
        return getJson("/files/spaces").getJSONArray("spaces");
    }

    JSONArray favorites() throws IOException, JSONException {
        return getJson("/files/favorites").getJSONArray("entries");
    }

    JSONArray list(String space, String path) throws IOException, JSONException {
        return getJson("/files/list?space=" + q(space) + "&path=" + q(path)).getJSONArray("entries");
    }

    /** Crée le dossier ; sans erreur s'il existe déjà. */
    void mkdir(String space, String path) throws IOException, JSONException {
        try {
            post("/files/mkdir", new JSONObject().put("space", space).put("path", path));
        } catch (Failure f) {
            if (f.status != 409) throw f;
        }
    }

    /** Crée un dossier et ses parents. */
    void mkdirs(String space, String path) throws IOException, JSONException {
        StringBuilder cur = new StringBuilder();
        for (String part : path.split("/")) {
            if (part.isEmpty()) continue;
            cur.append('/').append(part);
            mkdir(space, cur.toString());
        }
    }

    interface Progress {
        void sent(long bytes);

        boolean cancelled();
    }

    /**
     * Envoi par morceaux (comme Fichiers) : `conflict` = fail | rename | replace. Renvoie
     * l'élément créé, ou lève Failure(409) si le fichier existe et que `conflict` vaut fail.
     */
    JSONObject upload(String space, String path, long size, long mtime, String conflict,
                      InputStream in, Progress progress) throws IOException, JSONException {
        JSONObject start = new JSONObject(post("/files/uploads", new JSONObject()
                .put("space", space).put("path", path).put("size", size)
                .put("mtime", Math.max(0, mtime)).put("conflict", conflict)));
        String id = start.getString("id");
        int chunk = (int) Math.min(Math.max(start.optLong("chunkSize", 8L << 20), 256 << 10), 16L << 20);
        byte[] buf = new byte[chunk];
        long offset = 0;
        try {
            while (offset < size) {
                if (progress != null && progress.cancelled()) throw new Failure(0, "aborted", "");
                int n = readFully(in, buf, (int) Math.min(chunk, size - offset));
                if (n <= 0) throw new Failure(0, "short_read", "Fichier plus court que prévu.");
                byte[] part = n == buf.length ? buf : java.util.Arrays.copyOf(buf, n);
                call(req("/files/uploads/" + q(id)).header("Upload-Offset", String.valueOf(offset))
                        .put(RequestBody.create(part, BYTES)).build());
                offset += n;
                if (progress != null) progress.sent(offset);
            }
            return new JSONObject(call(req("/files/uploads/" + q(id) + "/complete")
                    .post(RequestBody.create(new byte[0], JSON)).build()));
        } catch (IOException | JSONException | RuntimeException e) {
            try {
                call(req("/files/uploads/" + q(id)).delete().build());
            } catch (IOException ignored) {
                // l'envoi expirera tout seul
            }
            throw e;
        }
    }

    private static int readFully(InputStream in, byte[] buf, int len) throws IOException {
        int total = 0;
        while (total < len) {
            int n = in.read(buf, total, len - total);
            if (n < 0) break;
            total += n;
        }
        return total;
    }

    /** Télécharge le contenu d'un fichier de Kumolys dans `dest`. */
    void download(long fileId, File dest) throws IOException {
        Request r = req("/files/" + fileId + "/content?download=1").get().build();
        try (Response res = HTTP.newCall(r).execute()) {
            if (!res.isSuccessful() || res.body() == null)
                throw new Failure(res.code(), "http_" + res.code(), "");
            try (InputStream in = res.body().byteStream(); OutputStream out = new FileOutputStream(dest)) {
                byte[] b = new byte[64 << 10];
                int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
            }
        }
    }
}
