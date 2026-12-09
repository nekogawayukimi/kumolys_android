package app.kumolys.cloud;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.provider.MediaStore;

/**
 * Tâches de fond, recalculées à chaque changement de réglage : relève des notifications toutes
 * les 15 minutes (aussi en secours du mode instantané), connexion permanente (mode instantané),
 * envoi automatique des photos.
 */
final class Background {
    static final int JOB_NOTIF = 10;
    static final int JOB_PHOTOS = 20;
    static final int JOB_PHOTOS_PERIODIC = 21;

    private Background() {}

    static boolean anyToken(Prefs p) {
        for (Prefs.Server s : p.servers()) if (p.token(s.origin) != null) return true;
        return false;
    }

    /** `foreground` : l'app est à l'écran, le service permanent peut démarrer. */
    static void sync(Context ctx, boolean foreground) {
        Prefs p = new Prefs(ctx);
        JobScheduler js = ctx.getSystemService(JobScheduler.class);
        String mode = p.notifMode();
        boolean tokens = anyToken(p);

        if (tokens && !Prefs.NOTIF_OFF.equals(mode)) {
            if (js.getPendingJob(JOB_NOTIF) == null)
                js.schedule(new JobInfo.Builder(JOB_NOTIF, new ComponentName(ctx, NotifyJob.class))
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setPeriodic(15 * 60 * 1000L)
                        .setPersisted(true)
                        .build());
        } else {
            js.cancel(JOB_NOTIF);
        }

        if (tokens && Prefs.NOTIF_INSTANT.equals(mode)) {
            if (foreground) NotifyService.start(ctx);
        } else {
            ctx.stopService(new Intent(ctx, NotifyService.class));
        }

        schedulePhotos(ctx, p);
    }

    static void schedulePhotos(Context ctx, Prefs p) {
        JobScheduler js = ctx.getSystemService(JobScheduler.class);
        String server = p.photoServer();
        if (!p.photosEnabled() || server == null || p.token(server) == null) {
            js.cancel(JOB_PHOTOS);
            js.cancel(JOB_PHOTOS_PERIODIC);
            return;
        }
        int net = p.photoWifiOnly() ? JobInfo.NETWORK_TYPE_UNMETERED : JobInfo.NETWORK_TYPE_ANY;
        // Nouvelle photo ou vidéo : la tâche part dès que les conditions sont réunies.
        js.schedule(new JobInfo.Builder(JOB_PHOTOS, new ComponentName(ctx, PhotoJob.class))
                .addTriggerContentUri(new JobInfo.TriggerContentUri(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                .addTriggerContentUri(new JobInfo.TriggerContentUri(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                        JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS))
                .setTriggerContentUpdateDelay(10_000)
                .setRequiredNetworkType(net)
                .setRequiresCharging(p.photoChargingOnly())
                .build());
        // Et toutes les 6 heures, pour reprendre un envoi interrompu.
        if (js.getPendingJob(JOB_PHOTOS_PERIODIC) == null)
            js.schedule(new JobInfo.Builder(JOB_PHOTOS_PERIODIC, new ComponentName(ctx, PhotoJob.class))
                    .setPeriodic(6 * 60 * 60 * 1000L)
                    .setRequiredNetworkType(net)
                    .setRequiresCharging(p.photoChargingOnly())
                    .setPersisted(true)
                    .build());
    }

    /** Réglages des photos changés : on repart des nouvelles contraintes. */
    static void resetPhotos(Context ctx) {
        JobScheduler js = ctx.getSystemService(JobScheduler.class);
        js.cancel(JOB_PHOTOS);
        js.cancel(JOB_PHOTOS_PERIODIC);
        schedulePhotos(ctx, new Prefs(ctx));
    }
}
