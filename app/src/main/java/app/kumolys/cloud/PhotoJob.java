package app.kumolys.cloud;

import android.Manifest;
import android.app.NotificationManager;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;

import java.io.InputStream;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Envoi automatique des photos et vidéos : à chaque nouvelle photo et toutes les 6 heures,
 * selon les conditions choisies (Wi-Fi, en charge). Reprend là où il s'était arrêté.
 */
public final class PhotoJob extends JobService {
    static final int JOB_NOW = 22;
    static volatile boolean running;
    static volatile int doneCount;
    static volatile int totalCount;

    private volatile boolean stopped;

    static void runNow(Context ctx) {
        Prefs p = new Prefs(ctx);
        ctx.getSystemService(JobScheduler.class).schedule(
                new JobInfo.Builder(JOB_NOW, new ComponentName(ctx, PhotoJob.class))
                        .setRequiredNetworkType(p.photoWifiOnly() ? JobInfo.NETWORK_TYPE_UNMETERED
                                : JobInfo.NETWORK_TYPE_ANY)
                        .build());
    }

    @Override
    public boolean onStartJob(JobParameters params) {
        if (running) return false;
        stopped = false;
        new Thread(() -> {
            boolean again = false;
            try {
                again = work();
            } finally {
                running = false;
                if (params.getJobId() == Background.JOB_PHOTOS) Background.schedulePhotos(this, new Prefs(this));
                jobFinished(params, again);
            }
        }).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        stopped = true;
        return true;
    }

    /** Envoie ce qui attend ; vrai s'il faut reprendre plus tard. */
    private boolean work() {
        Prefs p = new Prefs(this);
        String server = p.photoServer();
        String token = server == null ? null : p.token(server);
        if (!p.photosEnabled() || token == null || !Photos.allowed(this)) return false;
        Api api = new Api(server, token);
        NotificationManager nm = getSystemService(NotificationManager.class);
        Set<String> made = new HashSet<>();
        running = true;
        doneCount = 0;
        boolean original = Build.VERSION.SDK_INT >= 29
                && checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED;
        while (!stopped) {
            List<Photos.Item> batch = Photos.pending(this, p, 50);
            if (batch.isEmpty()) {
                p.setPhotoLastFull(System.currentTimeMillis());
                nm.cancel(Notifier.ID_PHOTOS);
                return false;
            }
            totalCount = doneCount + Photos.pending(this, p, 10_000).size();
            for (Photos.Item it : batch) {
                if (stopped) return true;
                if (Notifier.canPost(this))
                    nm.notify(Notifier.ID_PHOTOS, Notifier.progress(this, getString(R.string.photos_sending),
                            getString(R.string.photos_progress, doneCount + 1, totalCount), doneCount, totalCount, true));
                String folder = Photos.folderFor(p, it);
                try {
                    if (made.add(folder)) api.mkdirs(p.photoSpace(), folder);
                    Uri src = original ? MediaStore.setRequireOriginal(it.uri) : it.uri;
                    try (InputStream in = getContentResolver().openInputStream(src)) {
                        if (in == null) throw new java.io.FileNotFoundException();
                        String path = (folder.equals("/") ? "" : folder) + "/" + Saver.safeName(it.name);
                        api.upload(p.photoSpace(), path, it.size, it.taken, "fail", in, new Api.Progress() {
                            @Override
                            public void sent(long bytes) {}

                            @Override
                            public boolean cancelled() {
                                return stopped;
                            }
                        });
                    }
                } catch (Api.Failure f) {
                    // Déjà dans Kumolys (même nom) : on passe ; autre refus : on réessaiera.
                    if (f.status != 409 && f.status != 0) {
                        if (f.status == 401) p.setToken(server, null);
                        nm.cancel(Notifier.ID_PHOTOS);
                        return f.status != 401;
                    }
                    if (f.status == 0 && !"short_read".equals(f.code)) return true;
                } catch (java.io.FileNotFoundException e) {
                    // photo supprimée entre-temps : on passe
                } catch (Exception e) {
                    nm.cancel(Notifier.ID_PHOTOS);
                    return true;
                }
                p.setPhotoDone(it.added, it.id);
                doneCount++;
            }
        }
        return true;
    }
}
