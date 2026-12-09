package app.kumolys.cloud;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;

import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;

/**
 * Mode « Instantanées » : une connexion temps réel par serveur (Socket.IO de Kumolys, jeton
 * d'appareil dans Authorization, sans Origin), qui reçoit `notif:new` aussitôt. Service au
 * premier plan, signalé par une petite notification permanente, sans passer par Google.
 */
public final class NotifyService extends Service {
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, Link> links = new HashMap<>();
    private ConnectivityManager.NetworkCallback netCallback;

    static void start(Context ctx) {
        try {
            ctx.startForegroundService(new Intent(ctx, NotifyService.class));
        } catch (RuntimeException ignored) {
            // démarrage refusé en arrière-plan : la relève des 15 minutes prend le relais
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Prefs p = new Prefs(this);
        Notification n = serviceNotification(p);
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(Notifier.ID_SERVICE, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING);
        else startForeground(Notifier.ID_SERVICE, n);
        if (!Prefs.NOTIF_INSTANT.equals(p.notifMode()) || !Background.anyToken(p)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        refresh();
        if (netCallback == null) {
            netCallback = new ConnectivityManager.NetworkCallback() {
                @Override
                public void onAvailable(Network network) {
                    main.post(() -> {
                        for (Link l : links.values()) l.retryNow();
                    });
                }
            };
            getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(netCallback);
        }
        return START_STICKY;
    }

    private Notification serviceNotification(Prefs p) {
        StringBuilder hosts = new StringBuilder();
        for (Prefs.Server s : p.servers()) {
            if (p.token(s.origin) == null) continue;
            if (hosts.length() > 0) hosts.append(", ");
            hosts.append(android.net.Uri.parse(s.origin).getHost());
        }
        Intent settings = new Intent(this, PageActivity.class)
                .putExtra(PageActivity.EXTRA_PAGE, "settings")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return new Notification.Builder(this, Notifier.CH_SERVICE)
                .setSmallIcon(R.drawable.ic_stat_kumolys)
                .setColor(0xff3d78d6)
                .setContentText(getString(R.string.service_connected, hosts.toString()))
                .setOngoing(true)
                .setContentIntent(PendingIntent.getActivity(this, 1, settings,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE))
                .build();
    }

    /** Un lien par serveur qui a un jeton ; les autres sont fermés. */
    private void refresh() {
        Prefs p = new Prefs(this);
        Map<String, String> want = new HashMap<>();
        for (Prefs.Server s : p.servers()) {
            String t = p.token(s.origin);
            if (t != null) want.put(s.origin, t);
        }
        for (String o : links.keySet().toArray(new String[0]))
            if (!want.containsKey(o)) links.remove(o).close();
        for (Map.Entry<String, String> e : want.entrySet())
            if (!links.containsKey(e.getKey())) {
                Link l = new Link(e.getKey(), e.getValue());
                links.put(e.getKey(), l);
                l.connect();
            }
        if (links.isEmpty()) stopSelf();
    }

    @Override
    public void onDestroy() {
        for (Link l : links.values()) l.close();
        links.clear();
        if (netCallback != null)
            getSystemService(ConnectivityManager.class).unregisterNetworkCallback(netCallback);
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    /** Connexion Engine.IO 4 / Socket.IO 5 par WebSocket, reprise avec un délai croissant. */
    private final class Link extends WebSocketListener {
        final String origin;
        final String token;
        WebSocket ws;
        boolean closed;
        long delay = 2_000;
        final Runnable reconnect = this::connect;

        Link(String origin, String token) {
            this.origin = origin;
            this.token = token;
        }

        void connect() {
            if (closed) return;
            main.removeCallbacks(reconnect);
            String url = origin.replaceFirst("^http", "ws") + "/socket.io/?EIO=4&transport=websocket";
            Request r = new Request.Builder().url(url)
                    .header("Authorization", "Bearer " + token)
                    .header("User-Agent", Platform.userAgent())
                    .build();
            ws = Api.HTTP.newBuilder().pingInterval(0, java.util.concurrent.TimeUnit.SECONDS)
                    .readTimeout(70, java.util.concurrent.TimeUnit.SECONDS)
                    .build().newWebSocket(r, this);
        }

        void retryNow() {
            if (closed || ws != null) return;
            delay = 2_000;
            connect();
        }

        void close() {
            closed = true;
            main.removeCallbacks(reconnect);
            if (ws != null) ws.close(1000, null);
        }

        private void later() {
            ws = null;
            if (closed) return;
            main.removeCallbacks(reconnect);
            main.postDelayed(reconnect, delay);
            delay = Math.min(delay * 2, 5 * 60_000);
        }

        @Override
        public void onMessage(WebSocket socket, String text) {
            if (text.startsWith("0")) {
                socket.send("40"); // ouverture Engine.IO : connexion à l'espace de noms « / »
            } else if (text.equals("2")) {
                socket.send("3"); // ping du serveur
            } else if (text.startsWith("40")) {
                delay = 2_000;
                // Rattrape ce qui est arrivé pendant la coupure.
                new Thread(() -> NotifyJob.poll(NotifyService.this)).start();
            } else if (text.startsWith("44")) {
                socket.close(1000, null);
                checkRevoked();
            } else if (text.startsWith("42")) {
                event(text.substring(2));
            }
        }

        private void event(String payload) {
            try {
                JSONArray a = new JSONArray(payload);
                if (!"notif:new".equals(a.optString(0))) return;
                JSONObject data = a.optJSONObject(1);
                JSONObject item = data == null ? null : data.optJSONObject("item");
                if (item == null) return;
                Prefs p = new Prefs(NotifyService.this);
                if (Prefs.NOTIF_OFF.equals(p.notifMode())) return;
                if (!MainActivity.isShowing(origin)) Notifier.show(NotifyService.this, origin, item);
                p.setLastNotif(origin, item.optLong("id", -1));
            } catch (Exception ignored) {
                // message inattendu
            }
        }

        private void checkRevoked() {
            new Thread(() -> {
                try {
                    new Api(origin, token).unreadNotifications();
                } catch (Api.Failure f) {
                    if (f.status == 401) {
                        new Prefs(NotifyService.this).setToken(origin, null);
                        main.post(NotifyService.this::refresh);
                        return;
                    }
                } catch (Exception ignored) {
                    // réseau
                }
            }).start();
        }

        @Override
        public void onClosed(WebSocket socket, int code, String reason) {
            main.post(this::later);
        }

        @Override
        public void onFailure(WebSocket socket, Throwable t, Response response) {
            if (response != null && response.code() == 401) checkRevoked();
            main.post(this::later);
        }
    }
}
