package app.kumolys.cloud;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;


/**
 * Écrans propres à l'app (bienvenue, réglages, envoi des photos, envoyer dans Kumolys), en
 * HTML dans les assets. Leur pont `KumolysApp` n'existe que dans ces pages locales : la
 * WebView refuse toute autre adresse.
 */
public class PageActivity extends Activity {
    static final String EXTRA_PAGE = "page";
    static final String EXTRA_SERVER = "server";
    private static final int REQ_QR = 4300;
    private static final int REQ_MEDIA = 4301;
    private static final int REQ_NOTIF = 4302;
    private static final String ASSETS = "file:///android_asset/web/";

    final Handler main = new Handler(Looper.getMainLooper());
    Prefs prefs;
    WebView web;
    private String permissionCb;

    String page() {
        if (serverFromLink(getIntent().getData()) != null) return "welcome";
        String p = getIntent().getStringExtra(EXTRA_PAGE);
        return p == null ? "settings" : p;
    }

    String linkedServer() {
        String s = serverFromLink(getIntent().getData());
        return s != null ? s : getIntent().getStringExtra(EXTRA_SERVER);
    }

    @SuppressLint({"SetJavaScriptEnabled", "JavascriptInterface"})
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = new Prefs(this);
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xff0f1d3a);
        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
        getWindow().setStatusBarColor(0);
        getWindow().setNavigationBarColor(0);
        getWindow().setDecorFitsSystemWindows(false);
        WindowInsetsController c = getWindow().getInsetsController();
        if (c != null) c.setSystemBarsAppearance(0, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets b = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(b.left, b.top, b.right, b.bottom);
            return WindowInsets.CONSUMED;
        });
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowContentAccess(false);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);
        web.addJavascriptInterface(new LocalBridge(), "KumolysApp");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                String u = r.getUrl().toString();
                if (u.startsWith(ASSETS)) return false;
                if (u.startsWith("https://")) {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, r.getUrl()));
                    } catch (RuntimeException ignored) {
                        // pas de navigateur
                    }
                }
                return true;
            }
        });
        if (Build.VERSION.SDK_INT >= 33)
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
        web.loadUrl(ASSETS + page() + ".html");
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Lock.needed(this) && !"welcome".equals(page())) {
            Lock.authenticate(this, ok -> {
                if (!ok) finish();
            });
        }
        js("window.kumolysRefresh&&window.kumolysRefresh()");
    }

    @Override
    protected void onPause() {
        Lock.hidden();
        super.onPause();
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        back();
    }

    void back() {
        web.evaluateJavascript("window.kumolysBack?window.kumolysBack():false", r -> {
            if (!"true".equals(r)) finish();
        });
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacksAndMessages(null);
        web.destroy();
        super.onDestroy();
    }

    void js(String code) {
        main.post(() -> web.evaluateJavascript(code, null));
    }

    /** Réponse d'un appel asynchrone de la page : window.__cb(id, erreur, valeur). */
    void reply(String cb, String error, Object value) {
        String v = value == null ? "null" : value instanceof String ? JSONObject.quote((String) value) : value.toString();
        js("window.__cb&&window.__cb(" + JSONObject.quote(cb) + "," + (error == null ? "null" : JSONObject.quote(error))
                + "," + v + ")");
    }

    interface Task {
        Object run() throws Exception;
    }

    void async(String cb, Task task) {
        new Thread(() -> {
            try {
                reply(cb, null, task.run());
            } catch (Api.Failure f) {
                reply(cb, f.status == 0 ? "network" : f.code, null);
            } catch (java.net.UnknownHostException e) {
                reply(cb, "dns", null);
            } catch (javax.net.ssl.SSLException e) {
                reply(cb, "tls", null);
            } catch (java.io.IOException e) {
                reply(cb, "network", null);
            } catch (Exception e) {
                reply(cb, "error", null);
            }
        }).start();
    }

    /** Adresse saisie → origine https://hôte[:port], ou null si invalide. */
    static String normalize(String input) {
        if (input == null) return null;
        String s = input.trim();
        if (s.isEmpty()) return null;
        if (!s.matches("(?i)^[a-z][a-z0-9+.-]*://.*")) s = "https://" + s;
        Uri u = Uri.parse(s);
        String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase();
        String host = u.getHost();
        if (host == null || host.isEmpty() || host.contains(" ")) return null;
        boolean local = host.equals("127.0.0.1") || host.equals("localhost") || host.equals("10.0.2.2");
        if (scheme.equals("http") && !(BuildConfig.DEBUG && local)) scheme = "https";
        if (!scheme.equals("https") && !scheme.equals("http")) return null;
        return scheme + "://" + host.toLowerCase() + (u.getPort() == -1 ? "" : ":" + u.getPort());
    }

    /** Ouvre Kumolys sur ce serveur ; la fenêtre déjà ouverte est reprise si c'est le même. */
    void openKumolys(String origin) {
        boolean switching = !origin.equals(prefs.current()) || !MainActivity.alive;
        prefs.setCurrent(origin);
        Intent i = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (switching) i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(i);
        finish();
    }

    // ---- pont des pages locales

    class LocalBridge {
        @JavascriptInterface
        public String state() {
            try {
                JSONArray servers = new JSONArray();
                for (Prefs.Server s : prefs.servers())
                    servers.put(new JSONObject().put("origin", s.origin)
                            .put("host", Uri.parse(s.origin).getHost())
                            .put("user", s.user)
                            .put("connected", prefs.token(s.origin) != null));
                JSONObject o = new JSONObject()
                        .put("version", Platform.version())
                        .put("debug", BuildConfig.DEBUG)
                        .put("servers", servers)
                        .put("current", prefs.current() == null ? JSONObject.NULL : prefs.current())
                        .put("notifMode", prefs.notifMode())
                        .put("notifAllowed", Notifier.canPost(PageActivity.this))
                        .put("lock", prefs.lock())
                        .put("lockAvailable", Lock.available(PageActivity.this))
                        .put("photos", prefs.photosJson())
                        .put("mediaAllowed", Photos.allowed(PageActivity.this))
                        .put("server", linkedServer() == null ? JSONObject.NULL : linkedServer());
                extraState(o);
                return o.toString();
            } catch (JSONException e) {
                return "{}";
            }
        }

        @JavascriptInterface
        public void check(String cb, String input) {
            String origin = normalize(input);
            if (origin == null) {
                reply(cb, "invalid", null);
                return;
            }
            async(cb, () -> new JSONObject().put("origin", origin).put("version", Api.health(origin)));
        }

        @JavascriptInterface
        public void connect(String origin) {
            String o = normalize(origin);
            if (o == null) return;
            main.post(() -> {
                prefs.addServer(o);
                PageActivity.this.openKumolys(o);
            });
        }

        @JavascriptInterface
        public void use(String origin) {
            if (prefs.has(origin)) main.post(() -> PageActivity.this.openKumolys(origin));
        }

        @JavascriptInterface
        public void remove(String cb, String origin) {
            async(cb, () -> {
                String token = prefs.token(origin);
                if (token != null) {
                    try {
                        new Api(origin, token).revokeSelf();
                    } catch (Exception ignored) {
                        // hors connexion : l'appareil restera listé dans Kumolys, révocable là-bas
                    }
                }
                clearCookies(origin);
                prefs.removeServer(origin);
                main.post(() -> Background.sync(PageActivity.this, true));
                return true;
            });
        }

        @JavascriptInterface
        public void addServer() {
            main.post(() -> startActivity(new Intent(PageActivity.this, PageActivity.class)
                    .putExtra(EXTRA_PAGE, "welcome")));
        }

        @JavascriptInterface
        public void scanQr() {
            main.post(() -> {
                if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                    permissionCb = "qr";
                    requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_MEDIA);
                } else {
                    startActivityForResult(new Intent(PageActivity.this, QrActivity.class), REQ_QR);
                }
            });
        }

        @JavascriptInterface
        public void setNotifMode(String mode) {
            if (!mode.equals(Prefs.NOTIF_INSTANT) && !mode.equals(Prefs.NOTIF_PERIODIC)
                    && !mode.equals(Prefs.NOTIF_OFF)) return;
            main.post(() -> {
                prefs.setNotifMode(mode);
                if (!mode.equals(Prefs.NOTIF_OFF) && Build.VERSION.SDK_INT >= 33
                        && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                    requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF);
                Background.sync(PageActivity.this, true);
            });
        }

        @JavascriptInterface
        public void openChannels() {
            main.post(() -> startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())));
        }

        @JavascriptInterface
        public void setLock(String cb, boolean on) {
            main.post(() -> {
                if (!on) {
                    prefs.setLock(false);
                    reply(cb, null, false);
                    return;
                }
                Lock.authenticate(PageActivity.this, ok -> {
                    if (ok) prefs.setLock(true);
                    reply(cb, ok ? null : "cancelled", ok);
                });
            });
        }

        @JavascriptInterface
        public void open(String page) {
            if (!page.matches("^(settings|photos|welcome)$")) return;
            main.post(() -> startActivity(new Intent(PageActivity.this, PageActivity.class)
                    .putExtra(EXTRA_PAGE, page)));
        }

        @JavascriptInterface
        public void openKumolys() {
            String c = prefs.current();
            if (c != null) main.post(() -> PageActivity.this.openKumolys(c));
        }

        @JavascriptInterface
        public void close() {
            main.post(PageActivity.this::finish);
        }

        // ---- envoi des photos

        @JavascriptInterface
        public void setPhotos(String json) {
            try {
                prefs.setPhotos(new JSONObject(json));
            } catch (JSONException e) {
                return;
            }
            main.post(() -> Background.resetPhotos(PageActivity.this));
        }

        @JavascriptInterface
        public void askMedia(String cb) {
            main.post(() -> {
                if (Photos.allowed(PageActivity.this)) {
                    reply(cb, null, true);
                    return;
                }
                permissionCb = cb;
                requestPermissions(Photos.permissions(), REQ_MEDIA);
            });
        }

        @JavascriptInterface
        public void buckets(String cb) {
            async(cb, () -> new JSONArray(Photos.buckets(PageActivity.this)));
        }

        @JavascriptInterface
        public void photoStatus(String cb) {
            async(cb, () -> Photos.status(PageActivity.this));
        }

        @JavascriptInterface
        public void photosNow() {
            main.post(() -> PhotoJob.runNow(PageActivity.this));
        }

        // ---- dossiers de Kumolys (choix du dossier d'envoi)

        private Api api(String origin) throws Api.Failure {
            String token = prefs.token(origin);
            if (token == null) throw new Api.Failure(401, "not_connected", "");
            return new Api(origin, token);
        }

        @JavascriptInterface
        public void spaces(String cb, String origin) {
            async(cb, () -> api(origin).spaces());
        }

        @JavascriptInterface
        public void favorites(String cb, String origin) {
            async(cb, () -> api(origin).favorites());
        }

        @JavascriptInterface
        public void list(String cb, String origin, String space, String path) {
            async(cb, () -> api(origin).list(space, path));
        }

        @JavascriptInterface
        public void mkdir(String cb, String origin, String space, String path) {
            async(cb, () -> {
                api(origin).mkdir(space, path);
                return true;
            });
        }

        // ---- envoyer dans Kumolys (feuille « Partager »)

        @JavascriptInterface
        public void send(String origin, String space, String path, String conflict) {
            main.post(() -> sendShared(origin, space, path, conflict));
        }
    }

    /** Complété par l'écran d'envoi (fichiers partagés). */
    void extraState(JSONObject o) throws JSONException {}

    void sendShared(String origin, String space, String path, String conflict) {}

    static void clearCookies(String origin) {
        CookieManager cm = CookieManager.getInstance();
        String all = cm.getCookie(origin);
        if (all == null) return;
        for (String part : all.split(";")) {
            String name = part.split("=", 2)[0].trim();
            if (!name.isEmpty()) cm.setCookie(origin, name + "=; Max-Age=0; Path=/");
        }
        cm.flush();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (code == REQ_MEDIA && permissionCb != null) {
            String cb = permissionCb;
            permissionCb = null;
            if (cb.equals("qr")) {
                if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED)
                    startActivityForResult(new Intent(this, QrActivity.class), REQ_QR);
            } else {
                reply(cb, null, Photos.allowed(this));
            }
        }
        js("window.kumolysRefresh&&window.kumolysRefresh()");
        if (code == REQ_NOTIF) Background.sync(this, true);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (Lock.onResult(requestCode, resultCode)) return;
        if (requestCode == REQ_QR && resultCode == RESULT_OK && data != null) {
            String server = data.getStringExtra(EXTRA_SERVER);
            if (server != null) js("window.kumolysQr&&window.kumolysQr(" + JSONObject.quote(server) + ")");
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    /** kumolys://connect?server=… (code QR de Réglages › Appareils connectés). */
    static String serverFromLink(Uri u) {
        if (u == null || !"kumolys".equals(u.getScheme()) || !"connect".equals(u.getHost())) return null;
        return normalize(u.getQueryParameter("server"));
    }

}
