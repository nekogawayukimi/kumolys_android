package app.kumolys.cloud;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Réglages de l'app, gardés sur le téléphone : serveurs connus (et jeton d'appareil de chacun,
 * chiffré), notifications, verrouillage, envoi automatique des photos.
 */
final class Prefs {
    static final String NOTIF_INSTANT = "instant";
    static final String NOTIF_PERIODIC = "periodic";
    static final String NOTIF_OFF = "off";

    private final SharedPreferences sp;

    Prefs(Context ctx) {
        sp = ctx.getApplicationContext().getSharedPreferences("kumolys", Context.MODE_PRIVATE);
    }

    // ---- serveurs

    static final class Server {
        final String origin;
        final String user;

        Server(String origin, String user) {
            this.origin = origin;
            this.user = user;
        }
    }

    List<Server> servers() {
        List<Server> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp.getString("servers", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new Server(o.getString("origin"), o.optString("user", "")));
            }
        } catch (JSONException ignored) {
            // réglages abîmés : on repart de zéro
        }
        return out;
    }

    private void saveServers(List<Server> list) {
        JSONArray a = new JSONArray();
        try {
            for (Server s : list) a.put(new JSONObject().put("origin", s.origin).put("user", s.user));
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        sp.edit().putString("servers", a.toString()).apply();
    }

    String current() {
        String c = sp.getString("current", null);
        if (c != null) for (Server s : servers()) if (s.origin.equals(c)) return c;
        List<Server> all = servers();
        return all.isEmpty() ? null : all.get(0).origin;
    }

    void addServer(String origin) {
        List<Server> list = servers();
        boolean found = false;
        for (Server s : list) if (s.origin.equals(origin)) found = true;
        if (!found) list.add(new Server(origin, ""));
        saveServers(list);
        sp.edit().putString("current", origin).apply();
    }

    void setCurrent(String origin) {
        sp.edit().putString("current", origin).apply();
    }

    void setUser(String origin, String user) {
        List<Server> list = servers();
        for (int i = 0; i < list.size(); i++)
            if (list.get(i).origin.equals(origin)) list.set(i, new Server(origin, user));
        saveServers(list);
    }

    void removeServer(String origin) {
        List<Server> list = servers();
        List<Server> keep = new ArrayList<>();
        for (Server s : list) if (!s.origin.equals(origin)) keep.add(s);
        saveServers(keep);
        sp.edit().remove("token:" + origin).remove("lastNotif:" + origin).apply();
        if (origin.equals(sp.getString("current", null))) sp.edit().remove("current").apply();
        if (origin.equals(photoServer())) sp.edit().putBoolean("photos.enabled", false).apply();
    }

    boolean has(String origin) {
        for (Server s : servers()) if (s.origin.equals(origin)) return true;
        return false;
    }

    // ---- jetons d'appareil (chiffrés par le trousseau)

    String token(String origin) {
        return Secrets.open(sp.getString("token:" + origin, null));
    }

    void setToken(String origin, String token) {
        if (token == null) sp.edit().remove("token:" + origin).apply();
        else sp.edit().putString("token:" + origin, Secrets.seal(token)).apply();
    }

    // ---- notifications

    String notifMode() {
        return sp.getString("notif.mode", NOTIF_INSTANT);
    }

    void setNotifMode(String mode) {
        sp.edit().putString("notif.mode", mode).apply();
    }

    /** Plus grand numéro de notification déjà montré pour ce serveur (-1 : jamais relevé). */
    long lastNotif(String origin) {
        return sp.getLong("lastNotif:" + origin, -1);
    }

    void setLastNotif(String origin, long id) {
        if (id > lastNotif(origin)) sp.edit().putLong("lastNotif:" + origin, id).apply();
    }

    // ---- verrouillage

    boolean lock() {
        return sp.getBoolean("lock", false);
    }

    void setLock(boolean on) {
        sp.edit().putBoolean("lock", on).apply();
    }

    // ---- envoi automatique des photos

    boolean photosEnabled() {
        return sp.getBoolean("photos.enabled", false);
    }

    String photoServer() {
        return sp.getString("photos.server", null);
    }

    String photoSpace() {
        return sp.getString("photos.space", "home");
    }

    String photoPath() {
        return sp.getString("photos.path", "/Photos/Téléphone");
    }

    boolean photoByMonth() {
        return sp.getBoolean("photos.byMonth", true);
    }

    boolean photoWifiOnly() {
        return sp.getBoolean("photos.wifi", true);
    }

    boolean photoChargingOnly() {
        return sp.getBoolean("photos.charging", false);
    }

    /** Albums retenus (noms de dossiers MediaStore) ; vide = tous. */
    List<String> photoBuckets() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(sp.getString("photos.buckets", "[]"));
            for (int i = 0; i < a.length(); i++) out.add(a.getString(i));
        } catch (JSONException ignored) {
            // tous les albums
        }
        return out;
    }

    /** Photos ajoutées après ce moment (secondes, MediaStore.DATE_ADDED) : les seules envoyées. */
    long photoSince() {
        return sp.getLong("photos.since", 0);
    }

    long photoLastFull() {
        return sp.getLong("photos.lastFull", 0);
    }

    void setPhotoLastFull(long ms) {
        sp.edit().putLong("photos.lastFull", ms).apply();
    }

    /** Dernière photo envoyée (DATE_ADDED, puis identifiant MediaStore). */
    long photoDoneAdded() {
        return sp.getLong("photos.doneAdded", 0);
    }

    long photoDoneId() {
        return sp.getLong("photos.doneId", 0);
    }

    void setPhotoDone(long added, long id) {
        sp.edit().putLong("photos.doneAdded", added).putLong("photos.doneId", id).apply();
    }

    JSONObject photosJson() throws JSONException {
        return new JSONObject()
                .put("enabled", photosEnabled())
                .put("server", photoServer() == null ? JSONObject.NULL : photoServer())
                .put("space", photoSpace())
                .put("path", photoPath())
                .put("byMonth", photoByMonth())
                .put("wifi", photoWifiOnly())
                .put("charging", photoChargingOnly())
                .put("buckets", new JSONArray(photoBuckets()))
                .put("since", photoSince())
                .put("lastFull", photoLastFull());
    }

    /** Applique les réglages de la page « Envoi automatique des photos ». */
    void setPhotos(JSONObject o) throws JSONException {
        SharedPreferences.Editor e = sp.edit();
        boolean was = photosEnabled();
        boolean on = o.optBoolean("enabled", was);
        e.putBoolean("photos.enabled", on);
        if (o.has("server") && !o.isNull("server")) e.putString("photos.server", o.getString("server"));
        if (o.has("space")) e.putString("photos.space", o.getString("space"));
        if (o.has("path")) e.putString("photos.path", o.getString("path"));
        if (o.has("byMonth")) e.putBoolean("photos.byMonth", o.getBoolean("byMonth"));
        if (o.has("wifi")) e.putBoolean("photos.wifi", o.getBoolean("wifi"));
        if (o.has("charging")) e.putBoolean("photos.charging", o.getBoolean("charging"));
        if (o.has("buckets")) e.putString("photos.buckets", o.getJSONArray("buckets").toString());
        // Activation : seules les photos prises ensuite partent, sauf demande contraire.
        if (on && !was) {
            long since = o.optBoolean("includeOld", false) ? 0 : System.currentTimeMillis() / 1000;
            e.putLong("photos.since", since).putLong("photos.doneAdded", 0).putLong("photos.doneId", 0);
        }
        if (o.has("includeOld") && on && was && o.getBoolean("includeOld"))
            e.putLong("photos.since", 0);
        e.apply();
    }
}
