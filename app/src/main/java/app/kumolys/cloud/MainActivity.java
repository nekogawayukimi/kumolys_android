package app.kumolys.cloud;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.SslErrorHandler;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Fenêtre principale : l'interface tactile de l'instance Kumolys, dans une WebView. L'app y
 * ajoute le retour d'Android, les téléchargements, le choix de fichiers, « Ouvrir avec » et
 * « Envoyer vers » (pont `window.KumolysAndroid`, posé seulement dans la page de l'instance),
 * l'écran hors connexion, le verrouillage et l'inscription de l'appareil.
 */
public final class MainActivity extends Activity {
    static final String EXTRA_MAIL_SHARE = "mailShare";
    private static final int REQ_FILES = 4200;
    private static final int REQ_MEDIA_PERMS = 4201;
    private static final int REQ_NOTIF_PERM = 4202;
    private static final String NATIVE = "KumolysAndroidNative";
    private static final String SHARED_PREFIX = "/__kumolys-android/";

    private static volatile String showing;
    /** Une fenêtre principale existe (et montre le serveur courant). */
    static volatile boolean alive;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final String key = randomKey();
    private Prefs prefs;
    private String origin;
    private WebView web;
    private Screens screens;
    private ValueCallback<Uri[]> fileCallback;
    private PermissionRequest pendingPermission;
    private String pendingLink;
    private String sharedPath;
    private File sharedFile;
    private boolean pageReady;
    private boolean loadFailed;
    private ConnectivityManager.NetworkCallback netCallback;
    private final Runnable retry = this::retryLoad;
    private final Runnable register = this::registerDevice;

    /** Kumolys est-il à l'écran, sur ce serveur ? (pas de notification Android en double) */
    static boolean isShowing(String origin) {
        return origin != null && origin.equals(showing);
    }

    private static String randomKey() {
        byte[] b = new byte[24];
        new SecureRandom().nextBytes(b);
        return Base64.encodeToString(b, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    @SuppressLint({"SetJavaScriptEnabled", "JavascriptInterface"})
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = new Prefs(this);
        String wanted = getIntent().getStringExtra(Notifier.EXTRA_ORIGIN);
        if (wanted != null && prefs.has(wanted)) prefs.setCurrent(wanted);
        origin = prefs.current();
        if (origin == null) {
            startActivity(new Intent(this, PageActivity.class).putExtra(PageActivity.EXTRA_PAGE, "welcome"));
            finish();
            return;
        }

        alive = true;
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xff0f1d3a);
        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(-1, -1));
        screens = new Screens(this, root);
        setContentView(root);
        edgeToEdge(root);

        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setUserAgentString(s.getUserAgentString() + " " + Platform.uaToken());
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false);
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG);

        web.addJavascriptInterface(new Bridge(), NATIVE);
        web.setWebViewClient(new Client());
        web.setWebChromeClient(new Chrome());
        web.setDownloadListener(this::onDownload);

        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
        }

        handleIntent(getIntent());
        web.loadUrl(origin + "/");
        askNotificationPermission();
    }

    private void edgeToEdge(View root) {
        getWindow().setStatusBarColor(0x00000000);
        getWindow().setNavigationBarColor(0x00000000);
        getWindow().setDecorFitsSystemWindows(false);
        WindowInsetsController c = getWindow().getInsetsController();
        if (c != null) c.setSystemBarsAppearance(0, WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsets.CONSUMED;
        });
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String wanted = intent.getStringExtra(Notifier.EXTRA_ORIGIN);
        if (wanted != null && prefs.has(wanted) && !wanted.equals(origin)) {
            prefs.setCurrent(wanted);
            recreate();
            return;
        }
        handleIntent(intent);
        if (pageReady) deliverPending();
    }

    /** Lien de notification ou de raccourci (kumolys://open/<lien>), fichiers partagés vers Mail. */
    private void handleIntent(Intent intent) {
        Uri data = intent.getData();
        if (data != null && "kumolys".equals(data.getScheme()) && "open".equals(data.getHost())) {
            String link = data.getPath() == null ? "" : data.getPath().replaceFirst("^/", "");
            if (!link.isEmpty()) pendingLink = link;
        }
        long notif = intent.getLongExtra(Notifier.EXTRA_NOTIF, -1);
        if (notif >= 0) {
            Notifier.cancel(this, origin, notif);
            String token = prefs.token(origin);
            if (token != null) new Thread(() -> {
                try {
                    new Api(origin, token).markRead(notif);
                } catch (Exception ignored) {
                    // reste non lue
                }
            }).start();
        }
        String share = intent.getStringExtra(EXTRA_MAIL_SHARE);
        if (share != null) {
            File f = new File(share);
            boolean ours;
            try {
                ours = f.getCanonicalPath().startsWith(
                        new File(getCacheDir(), ShareActivity.MAIL_DIR).getCanonicalPath() + File.separator);
            } catch (IOException e) {
                ours = false;
            }
            if (ours && f.isFile()) {
                sharedFile = f;
                sharedPath = SHARED_PREFIX + randomKey() + ".json";
            }
        }
        intent.removeExtra(EXTRA_MAIL_SHARE);
        intent.removeExtra(Notifier.EXTRA_NOTIF);
        intent.setData(null);
    }

    @Override
    protected void onResume() {
        super.onResume();
        showing = origin;
        if (Lock.needed(this)) {
            screens.showLock(() -> Lock.authenticate(this, ok -> {
                if (ok) screens.hideLock();
            }));
            Lock.authenticate(this, ok -> {
                if (ok) screens.hideLock();
            });
        }
        Background.sync(this, true);
        if (pageReady && prefs.token(origin) == null) main.post(register);
        if (netCallback == null) {
            netCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    main.post(() -> {
                        if (loadFailed) retryLoad();
                    });
                }
            };
            getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(netCallback);
        }
    }

    @Override
    protected void onPause() {
        showing = null;
        Lock.hidden();
        main.removeCallbacks(register);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (web != null) alive = false;
        if (netCallback != null)
            getSystemService(ConnectivityManager.class).unregisterNetworkCallback(netCallback);
        main.removeCallbacksAndMessages(null);
        if (web != null) web.destroy();
        super.onDestroy();
    }

    // ---- retour

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        back();
    }

    private void back() {
        if (screens.lockShown()) {
            moveTaskToBack(true);
            return;
        }
        if (!pageReady || loadFailed) {
            if (web.canGoBack()) web.goBack();
            else moveTaskToBack(true);
            return;
        }
        web.evaluateJavascript("(()=>{const e=new CustomEvent('kumolys:android-back',{cancelable:true});"
                + "window.dispatchEvent(e);return e.defaultPrevented})()", r -> {
            if ("true".equals(r)) return;
            if (web.canGoBack()) web.goBack();
            else moveTaskToBack(true);
        });
    }

    // ---- page de l'instance

    private boolean sameOrigin(Uri u) {
        if (u == null || u.getScheme() == null || u.getHost() == null) return false;
        Uri o = Uri.parse(origin);
        return u.getScheme().equalsIgnoreCase(o.getScheme()) && u.getHost().equalsIgnoreCase(o.getHost())
                && port(u) == port(o);
    }

    private static int port(Uri u) {
        if (u.getPort() != -1) return u.getPort();
        return "http".equalsIgnoreCase(u.getScheme()) ? 80 : 443;
    }

    private final class Client extends WebViewClient {
        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
            Uri u = req.getUrl();
            String scheme = u.getScheme() == null ? "" : u.getScheme().toLowerCase();
            if (sameOrigin(u)) return false;
            if (scheme.equals("mailto")) {
                openLink("mail:" + u);
                return true;
            }
            // Connexion unique par un autre site, tant que l'appareil n'est pas inscrit.
            if (scheme.equals("https") && req.isForMainFrame() && prefs.token(origin) == null)
                return false;
            openExternal(u);
            return true;
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
            Uri u = req.getUrl();
            if (sharedPath != null && sharedFile != null && sameOrigin(u)
                    && sharedPath.equals(u.getPath()) && "GET".equals(req.getMethod())) {
                try {
                    Map<String, String> h = new HashMap<>();
                    h.put("Cache-Control", "no-store");
                    return new WebResourceResponse("application/json", "utf-8", 200, "OK", h,
                            new FileInputStream(sharedFile));
                } catch (IOException e) {
                    return null;
                }
            }
            return null;
        }

        @Override
        public void onPageStarted(WebView view, String url, Bitmap favicon) {
            pageReady = false;
        }

        @Override
        public void onPageFinished(WebView view, String url) {
            if (loadFailed) return;
            if (!sameOrigin(Uri.parse(url))) return;
            pageReady = true;
            screens.hideOffline();
            view.evaluateJavascript(bridgeScript(), null);
            deliverPending();
            main.removeCallbacks(register);
            main.postDelayed(register, 1500);
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError err) {
            if (!req.isForMainFrame()) return;
            showOffline(false);
        }

        @Override
        public void onReceivedHttpError(WebView view, WebResourceRequest req, WebResourceResponse res) {
            // 502/503/504 d'un proxy devant l'instance : serveur arrêté ou en mise à jour.
            if (req.isForMainFrame() && res.getStatusCode() >= 502 && res.getStatusCode() <= 504)
                showOffline(false);
        }

        @SuppressLint("WebViewClientOnReceivedSslError")
        @Override
        public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
            handler.cancel();
            if (sameOrigin(Uri.parse(error.getUrl()))) showOffline(true);
        }
    }

    private void showOffline(boolean certificate) {
        loadFailed = true;
        pageReady = false;
        screens.showOffline(Uri.parse(origin).getHost(), certificate, this::retryLoad,
                () -> startActivity(new Intent(this, PageActivity.class)
                        .putExtra(PageActivity.EXTRA_PAGE, "settings")));
        main.removeCallbacks(retry);
        main.postDelayed(retry, 20_000);
    }

    private void retryLoad() {
        main.removeCallbacks(retry);
        loadFailed = false;
        String url = web.getUrl();
        if (url == null || !sameOrigin(Uri.parse(url))) url = origin + "/";
        web.loadUrl(url);
    }

    private void openExternal(Uri u) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, u).addCategory(Intent.CATEGORY_BROWSABLE));
        } catch (RuntimeException e) {
            Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show();
        }
    }

    /** Pont posé dans la page de l'instance : la clé reste dans la fermeture, hors de window. */
    private String bridgeScript() {
        return "(function(k){if(window.KumolysAndroid)return;var N=window." + NATIVE + ";if(!N)return;"
                + "var f=function(x){return [k,Number(x&&x.id)||0,String(x&&x.name||''),String(x&&x.mime||'')]};"
                + "window.KumolysAndroid=Object.freeze({version:" + JSONObject.quote(Platform.version()) + ","
                + "openWith:function(x){N.openWith.apply(N,f(x))},"
                + "sendTo:function(x){N.sendTo.apply(N,f(x))},"
                + "openSettings:function(){N.openSettings(k)}});"
                + "window.dispatchEvent(new Event('kumolys:android-ready'));"
                + "})(" + JSONObject.quote(key) + ")";
    }

    /** Lien en attente (notification, raccourci) et fichiers partagés vers Mail. */
    private void deliverPending() {
        if (sharedPath != null) {
            String path = sharedPath;
            web.evaluateJavascript("fetch(" + JSONObject.quote(path) + ",{cache:'no-store'})"
                    + ".then(function(r){return r.json()}).then(function(l){window.__kumolysSharedMail=l;"
                    + "window.dispatchEvent(new CustomEvent('kumolys:open-link',{detail:'mail:mailto:'}))})", null);
            sharedPath = null;
            main.postDelayed(() -> {
                if (sharedFile != null) sharedFile.delete();
                sharedFile = null;
            }, 60_000);
        }
        if (pendingLink != null) {
            openLink(pendingLink);
            pendingLink = null;
        }
    }

    private void openLink(String link) {
        web.evaluateJavascript("window.dispatchEvent(new CustomEvent('kumolys:open-link',{detail:"
                + JSONObject.quote(link) + "}))", null);
    }

    /**
     * Une fois connecté dans la page (cookie de session), demande un jeton d'appareil pour les
     * tâches de fond. Réessaie tant que la personne n'est pas connectée.
     */
    private void registerDevice() {
        if (!pageReady || prefs.token(origin) != null || isFinishing()) return;
        JSONObject body = new JSONObject();
        try {
            body.put("name", Platform.deviceName()).put("os", Platform.osName())
                    .put("appVersion", Platform.version());
        } catch (Exception ignored) {
            // impossible
        }
        String js = "(function(k){var N=window." + NATIVE + ";if(!N)return;"
                + "fetch('" + Api.PREFIX + "/auth/me',{credentials:'same-origin',cache:'no-store'})"
                + ".then(function(r){return r.ok?r.json():null}).then(function(me){if(!me||!me.user)return;"
                + "return fetch('" + Api.PREFIX + "/me/devices/android',{method:'POST',credentials:'same-origin',"
                + "headers:{'Content-Type':'application/json','X-Kumolys-Request':'1'},body:" + JSONObject.quote(body.toString()) + "})"
                + ".then(function(r){return r.ok?r.json():null}).then(function(d){"
                + "if(d&&d.token)N.deviceToken(k,d.token,String(me.user.username||''))})}).catch(function(){})"
                + "})(" + JSONObject.quote(key) + ")";
        web.evaluateJavascript(js, null);
        main.postDelayed(register, 10_000);
    }

    // ---- pont JavaScript (appelé hors du fil principal)

    private final class Bridge {
        private boolean ok(String k) {
            return key.equals(k);
        }

        @JavascriptInterface
        public String version() {
            return Platform.version();
        }

        @JavascriptInterface
        public void openWith(String k, double id, String name, String mime) {
            if (ok(k)) main.post(() -> fetchFile((long) id, name, mime, false));
        }

        @JavascriptInterface
        public void sendTo(String k, double id, String name, String mime) {
            if (ok(k)) main.post(() -> fetchFile((long) id, name, mime, true));
        }

        @JavascriptInterface
        public void openSettings(String k) {
            if (ok(k)) main.post(() -> startActivity(new Intent(MainActivity.this, PageActivity.class)
                    .putExtra(PageActivity.EXTRA_PAGE, "settings")));
        }

        @JavascriptInterface
        public void deviceToken(String k, String token, String user) {
            if (!ok(k) || token == null || !token.matches("^kmd_[A-Za-z0-9_-]{43}$")) return;
            main.post(() -> {
                if (prefs.token(origin) != null) return;
                prefs.setToken(origin, token);
                if (user != null && !user.isEmpty()) prefs.setUser(origin, user);
                main.removeCallbacks(register);
                Background.sync(MainActivity.this, true);
            });
        }

        @JavascriptInterface
        public void saveBlob(String k, String name, String mime, String base64) {
            if (!ok(k)) return;
            try {
                Saver.save(MainActivity.this, name, mime, Base64.decode(base64, Base64.DEFAULT));
                main.post(() -> Toast.makeText(MainActivity.this,
                        getString(R.string.saved_to_downloads, Saver.safeName(name)), Toast.LENGTH_SHORT).show());
            } catch (IOException | IllegalArgumentException e) {
                main.post(() -> Toast.makeText(MainActivity.this, R.string.save_failed, Toast.LENGTH_LONG).show());
            }
        }
    }

    /** Télécharge le fichier dans le cache puis le passe à une app du téléphone. */
    private void fetchFile(long id, String name, String mime, boolean send) {
        if (id <= 0) return;
        Toast.makeText(this, getString(R.string.preparing, name), Toast.LENGTH_SHORT).show();
        String token = prefs.token(origin);
        String cookie = CookieManager.getInstance().getCookie(origin);
        new Thread(() -> {
            try {
                File dir = new File(OpenProvider.root(this), String.valueOf(id));
                deleteTree(dir);
                if (!dir.mkdirs()) throw new IOException("cache");
                File dest = new File(dir, Saver.safeName(name));
                new Api(origin, token).withCookie(token == null ? cookie : null).download(id, dest);
                Uri uri = OpenProvider.uriFor(this, dest);
                String type = mime == null || mime.isEmpty() ? getContentResolver().getType(uri) : mime;
                Intent i;
                if (send) {
                    i = new Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri);
                    i.setClipData(ClipData.newRawUri(name, uri));
                } else {
                    i = new Intent(Intent.ACTION_VIEW).setDataAndType(uri, type);
                }
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                Intent chooser = Intent.createChooser(i, getString(send ? R.string.send_to : R.string.open_with));
                main.post(() -> {
                    try {
                        startActivity(chooser);
                    } catch (RuntimeException e) {
                        Toast.makeText(this, R.string.no_app, Toast.LENGTH_SHORT).show();
                    }
                });
            } catch (Exception e) {
                main.post(() -> Toast.makeText(this, R.string.download_failed, Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        //noinspection ResultOfMethodCallIgnored
        f.delete();
    }

    // ---- téléchargements (« Enregistrer sur le téléphone »)

    private void onDownload(String url, String ua, String disposition, String mime, long length) {
        Uri u = Uri.parse(url);
        String name = URLUtil.guessFileName(url, disposition, mime);
        if (url.startsWith("blob:")) {
            web.evaluateJavascript("(function(k){fetch(" + JSONObject.quote(url) + ").then(function(r){return r.blob()})"
                    + ".then(function(b){var fr=new FileReader();fr.onload=function(){"
                    + "window." + NATIVE + ".saveBlob(k," + JSONObject.quote(name) + ",b.type||'',"
                    + "String(fr.result).replace(/^data:[^,]*,/,''))};fr.readAsDataURL(b)})})(" + JSONObject.quote(key) + ")",
                    null);
            return;
        }
        if (url.startsWith("data:")) {
            int comma = url.indexOf(',');
            if (comma > 0 && url.substring(0, comma).endsWith(";base64")) {
                try {
                    Saver.save(this, name, mime, Base64.decode(url.substring(comma + 1), Base64.DEFAULT));
                    Toast.makeText(this, getString(R.string.saved_to_downloads, name), Toast.LENGTH_SHORT).show();
                } catch (IOException | IllegalArgumentException e) {
                    Toast.makeText(this, R.string.save_failed, Toast.LENGTH_LONG).show();
                }
            }
            return;
        }
        if (!"https".equals(u.getScheme()) && !"http".equals(u.getScheme())) return;
        if (Build.VERSION.SDK_INT < 29 && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, REQ_MEDIA_PERMS);
            Toast.makeText(this, R.string.retry_after_permission, Toast.LENGTH_LONG).show();
            return;
        }
        DownloadManager.Request r = new DownloadManager.Request(u)
                .setTitle(name)
                .setMimeType(mime)
                .addRequestHeader("User-Agent", ua)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS,
                        Saver.FOLDER + "/" + Saver.safeName(name));
        if (sameOrigin(u)) {
            String cookie = CookieManager.getInstance().getCookie(url);
            if (cookie != null) r.addRequestHeader("Cookie", cookie);
        }
        getSystemService(DownloadManager.class).enqueue(r);
        Toast.makeText(this, getString(R.string.downloading, name), Toast.LENGTH_SHORT).show();
    }

    // ---- choix de fichiers, appareil photo et micro (visio de Cal)

    private final class Chrome extends WebChromeClient {
        private View custom;
        private CustomViewCallback customCallback;

        @Override
        public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
            if (fileCallback != null) fileCallback.onReceiveValue(null);
            fileCallback = callback;
            Intent i = params.createIntent();
            if (params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE)
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            try {
                startActivityForResult(Intent.createChooser(i, null), REQ_FILES);
            } catch (RuntimeException e) {
                fileCallback = null;
                return false;
            }
            return true;
        }

        @Override
        public void onPermissionRequest(PermissionRequest request) {
            if (!sameOrigin(request.getOrigin())) {
                request.deny();
                return;
            }
            List<String> need = new ArrayList<>();
            for (String r : request.getResources()) {
                if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r)
                        && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED)
                    need.add(Manifest.permission.CAMERA);
                if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)
                        && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
                    need.add(Manifest.permission.RECORD_AUDIO);
            }
            if (need.isEmpty()) {
                request.grant(request.getResources());
            } else {
                pendingPermission = request;
                requestPermissions(need.toArray(new String[0]), REQ_MEDIA_PERMS);
            }
        }

        @Override
        public void onShowCustomView(View view, CustomViewCallback callback) {
            custom = view;
            customCallback = callback;
            ((FrameLayout) getWindow().getDecorView()).addView(view, new FrameLayout.LayoutParams(-1, -1));
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) c.hide(WindowInsets.Type.systemBars());
        }

        @Override
        public void onHideCustomView() {
            if (custom != null) ((FrameLayout) getWindow().getDecorView()).removeView(custom);
            custom = null;
            if (customCallback != null) customCallback.onCustomViewHidden();
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) c.show(WindowInsets.Type.systemBars());
        }

        @Override
        public boolean onCreateWindow(WebView view, boolean dialog, boolean user, android.os.Message msg) {
            // Nouvel onglet : on attrape son adresse, puis Kumolys ou le navigateur l'ouvre.
            WebView probe = new WebView(MainActivity.this);
            probe.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                    Uri u = req.getUrl();
                    if (sameOrigin(u)) web.loadUrl(u.toString());
                    else openExternal(u);
                    v.destroy();
                    return true;
                }
            });
            ((WebView.WebViewTransport) msg.obj).setWebView(probe);
            msg.sendToTarget();
            return true;
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        if (code == REQ_MEDIA_PERMS && pendingPermission != null) {
            PermissionRequest p = pendingPermission;
            pendingPermission = null;
            boolean all = true;
            for (int r : results) all &= r == PackageManager.PERMISSION_GRANTED;
            if (all) p.grant(p.getResources());
            else p.deny();
        }
        if (code == REQ_NOTIF_PERM) Background.sync(this, true);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (Lock.onResult(requestCode, resultCode)) return;
        if (requestCode == REQ_FILES && fileCallback != null) {
            Uri[] result = null;
            if (resultCode == RESULT_OK && data != null) {
                ClipData clip = data.getClipData();
                if (clip != null && clip.getItemCount() > 0) {
                    result = new Uri[clip.getItemCount()];
                    for (int i = 0; i < clip.getItemCount(); i++) result[i] = clip.getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    result = new Uri[]{data.getData()};
                }
            }
            fileCallback.onReceiveValue(result);
            fileCallback = null;
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 && !Prefs.NOTIF_OFF.equals(prefs.notifMode())
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF_PERM);
    }
}
