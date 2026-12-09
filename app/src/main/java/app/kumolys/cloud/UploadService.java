package app.kumolys.cloud;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.IBinder;
import android.provider.OpenableColumns;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/** Envoi des fichiers partagés vers « Kumolys · Fichiers », au premier plan, avec avancement. */
public final class UploadService extends Service {
    static final String EXTRA_ORIGIN = "origin";
    static final String EXTRA_SPACE = "space";
    static final String EXTRA_PATH = "path";
    static final String EXTRA_CONFLICT = "conflict";
    static final String EXTRA_URIS = "uris";

    private final ExecutorService queue = Executors.newSingleThreadExecutor();
    private final AtomicInteger jobs = new AtomicInteger();

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void foreground(Notification n) {
        if (Build.VERSION.SDK_INT >= 34)
            startForeground(Notifier.ID_UPLOAD, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        else startForeground(Notifier.ID_UPLOAD, n);
    }

    @SuppressWarnings("deprecation")
    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        foreground(Notifier.progress(this, getString(R.string.upload_title), "", 0, 0, true));
        if (intent == null) {
            stopSelfIfIdle();
            return START_NOT_STICKY;
        }
        String origin = intent.getStringExtra(EXTRA_ORIGIN);
        String space = intent.getStringExtra(EXTRA_SPACE);
        String path = intent.getStringExtra(EXTRA_PATH);
        String conflict = intent.getStringExtra(EXTRA_CONFLICT);
        ArrayList<Uri> uris = intent.getParcelableArrayListExtra(EXTRA_URIS);
        if (origin == null || space == null || path == null || uris == null) {
            stopSelfIfIdle();
            return START_NOT_STICKY;
        }
        if (!"replace".equals(conflict) && !"fail".equals(conflict)) conflict = "rename";
        String c = conflict;
        jobs.incrementAndGet();
        queue.execute(() -> {
            try {
                run(origin, space, path, c, uris);
            } finally {
                jobs.decrementAndGet();
                stopSelfIfIdle();
            }
        });
        return START_NOT_STICKY;
    }

    private void stopSelfIfIdle() {
        if (jobs.get() == 0) {
            stopForeground(STOP_FOREGROUND_REMOVE);
            stopSelf();
        }
    }

    private void run(String origin, String space, String folder, String conflict, ArrayList<Uri> uris) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        String token = new Prefs(this).token(origin);
        int ok = 0;
        int failed = 0;
        String where = folder.equals("/") ? "" : folder;
        if (token == null) {
            failed = uris.size();
        } else {
            Api api = new Api(origin, token);
            for (int i = 0; i < uris.size(); i++) {
                Uri u = uris.get(i);
                String name = "fichier";
                long size = -1;
                try (Cursor cur = getContentResolver().query(u,
                        new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
                    if (cur != null && cur.moveToFirst()) {
                        if (cur.getString(0) != null) name = cur.getString(0);
                        if (!cur.isNull(1)) size = cur.getLong(1);
                    }
                } catch (RuntimeException ignored) {
                    // sans métadonnées
                }
                name = Saver.safeName(name);
                String text = getString(R.string.upload_progress, i + 1, uris.size(), name);
                foreground(Notifier.progress(this, getString(R.string.upload_title), text, i, uris.size(), true));
                try {
                    if (size < 0) size = measure(u);
                    try (InputStream in = getContentResolver().openInputStream(u)) {
                        if (in == null) throw new java.io.FileNotFoundException();
                        api.upload(space, where + "/" + name, size, System.currentTimeMillis(), conflict, in, null);
                    }
                    ok++;
                } catch (Exception e) {
                    failed++;
                }
            }
        }
        String link = "files:" + space + "|" + folder;
        Intent open = new Intent(this, MainActivity.class).setAction(Intent.ACTION_VIEW)
                .setData(Uri.parse("kumolys://open/" + Uri.encode(link)))
                .putExtra(Notifier.EXTRA_ORIGIN, origin)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        Notification done = new Notification.Builder(this, Notifier.CH_UPLOADS)
                .setSmallIcon(R.drawable.ic_stat_kumolys)
                .setColor(0xff3d78d6)
                .setContentTitle(failed == 0
                        ? getResources().getQuantityString(R.plurals.upload_done, ok, ok)
                        : getResources().getQuantityString(R.plurals.upload_failed, failed, failed))
                .setContentText(folder)
                .setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(this, link.hashCode(), open,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE))
                .build();
        if (Notifier.canPost(this)) nm.notify(Notifier.ID_UPLOAD + 1000 + Math.floorMod(link.hashCode(), 1000), done);
    }

    private long measure(Uri u) throws java.io.IOException {
        long n = 0;
        try (InputStream in = getContentResolver().openInputStream(u)) {
            if (in == null) throw new java.io.FileNotFoundException();
            byte[] b = new byte[64 << 10];
            int r;
            while ((r = in.read(b)) > 0) n += r;
        }
        return n;
    }

    @Override
    public void onDestroy() {
        queue.shutdownNow();
        super.onDestroy();
    }
}
