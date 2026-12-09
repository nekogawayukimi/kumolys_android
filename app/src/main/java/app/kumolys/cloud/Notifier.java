package app.kumolys.cloud;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;

import org.json.JSONObject;

/**
 * Notifications Android des notifications de Kumolys : un canal par app (Mail, Cal, Fichiers,
 * mentions et co-édition, le reste), que la personne règle dans les paramètres d'Android.
 */
final class Notifier {
    static final String CH_MAIL = "mail";
    static final String CH_CAL = "cal";
    static final String CH_FILES = "files";
    static final String CH_MENTIONS = "mentions";
    static final String CH_OTHER = "other";
    static final String CH_SERVICE = "service";
    static final String CH_UPLOADS = "uploads";

    static final String ACTION_READ = "app.kumolys.cloud.action.READ";
    static final String EXTRA_ORIGIN = "origin";
    static final String EXTRA_LINK = "link";
    static final String EXTRA_NOTIF = "notif";

    static final int ID_SERVICE = 1;
    static final int ID_UPLOAD = 2;
    static final int ID_PHOTOS = 3;

    private Notifier() {}

    static void createChannels(Context ctx) {
        NotificationManager nm = ctx.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH_MAIL,
                ctx.getString(R.string.channel_mail), NotificationManager.IMPORTANCE_HIGH));
        nm.createNotificationChannel(new NotificationChannel(CH_CAL,
                ctx.getString(R.string.channel_cal), NotificationManager.IMPORTANCE_HIGH));
        nm.createNotificationChannel(new NotificationChannel(CH_FILES,
                ctx.getString(R.string.channel_files), NotificationManager.IMPORTANCE_DEFAULT));
        nm.createNotificationChannel(new NotificationChannel(CH_MENTIONS,
                ctx.getString(R.string.channel_mentions), NotificationManager.IMPORTANCE_HIGH));
        nm.createNotificationChannel(new NotificationChannel(CH_OTHER,
                ctx.getString(R.string.channel_other), NotificationManager.IMPORTANCE_DEFAULT));
        NotificationChannel service = new NotificationChannel(CH_SERVICE,
                ctx.getString(R.string.channel_service), NotificationManager.IMPORTANCE_MIN);
        service.setShowBadge(false);
        nm.createNotificationChannel(service);
        NotificationChannel uploads = new NotificationChannel(CH_UPLOADS,
                ctx.getString(R.string.channel_uploads), NotificationManager.IMPORTANCE_LOW);
        uploads.setShowBadge(false);
        nm.createNotificationChannel(uploads);
    }

    /** Canal d'une notification de Kumolys, d'après son app et son genre. */
    static String channelFor(String app, String kind) {
        String k = kind == null ? "" : kind.toLowerCase();
        if (k.contains("mention") || k.contains("comment") || k.contains("collab")) return CH_MENTIONS;
        if (app == null) return CH_OTHER;
        switch (app) {
            case "mail":
                return CH_MAIL;
            case "cal":
            case "calendar":
                return CH_CAL;
            case "files":
                return CH_FILES;
            default:
                return CH_OTHER;
        }
    }

    private static int notifId(String origin, long id) {
        return 1000 + ((origin.hashCode() * 31 + Long.hashCode(id)) & 0x3fffffff);
    }

    /** Ouvre Kumolys sur le lien de la notification (`<app>:<cible>`), sur ce serveur. */
    static PendingIntent openIntent(Context ctx, String origin, String link, long notif) {
        Intent i = new Intent(ctx, MainActivity.class)
                .setAction(Intent.ACTION_VIEW)
                .setData(Uri.parse("kumolys://open/" + Uri.encode(link == null ? "" : link)))
                .putExtra(EXTRA_ORIGIN, origin)
                .putExtra(EXTRA_NOTIF, notif)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(ctx, notifId(origin, notif), i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    static void show(Context ctx, String origin, JSONObject item) {
        long id = item.optLong("id", -1);
        if (id < 0 || !item.isNull("readAt")) return;
        String app = item.optString("app", "");
        String title = item.optString("title", "Kumolys");
        String body = item.isNull("body") ? "" : item.optString("body", "");
        String link = item.isNull("link") ? null : item.optString("link", null);
        String channel = channelFor(app, item.optString("kind", ""));

        Intent read = new Intent(ctx, NotifActionReceiver.class).setAction(ACTION_READ)
                .putExtra(EXTRA_ORIGIN, origin).putExtra(EXTRA_NOTIF, id);
        PendingIntent readPi = PendingIntent.getBroadcast(ctx, notifId(origin, id), read,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = new Notification.Builder(ctx, channel)
                .setSmallIcon(R.drawable.ic_stat_kumolys)
                .setColor(0xff3d78d6)
                .setContentTitle(title)
                .setContentText(body)
                .setStyle(new Notification.BigTextStyle().bigText(body))
                .setSubText(appLabel(ctx, app))
                .setAutoCancel(true)
                .setGroup(origin + "/" + channel)
                .setContentIntent(openIntent(ctx, origin, link, id))
                .addAction(new Notification.Action.Builder(null,
                        ctx.getString(R.string.action_mark_read), readPi).build());
        String created = item.optString("createdAt", "");
        try {
            if (!created.isEmpty()) b.setWhen(java.time.Instant.parse(created).toEpochMilli()).setShowWhen(true);
        } catch (RuntimeException ignored) {
            // date illisible : heure de réception
        }
        if (!canPost(ctx)) return;
        ctx.getSystemService(NotificationManager.class).notify(notifId(origin, id), b.build());
    }

    static void cancel(Context ctx, String origin, long id) {
        ctx.getSystemService(NotificationManager.class).cancel(notifId(origin, id));
    }

    static boolean canPost(Context ctx) {
        if (Build.VERSION.SDK_INT >= 33
                && ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
        return ctx.getSystemService(NotificationManager.class).areNotificationsEnabled();
    }

    static String appLabel(Context ctx, String app) {
        if (app == null) return "Kumolys";
        switch (app) {
            case "mail":
                return "Mail";
            case "cal":
            case "calendar":
                return "Cal";
            case "files":
                return ctx.getString(R.string.app_files);
            case "substation":
                return "Substation";
            case "contacts":
                return "Contacts";
            default:
                return "Kumolys";
        }
    }

    /** Notification d'avancement (envois de fichiers et de photos). */
    static Notification progress(Context ctx, String title, String text, int done, int total,
                                 boolean ongoing) {
        Notification.Builder b = new Notification.Builder(ctx, CH_UPLOADS)
                .setSmallIcon(R.drawable.ic_stat_kumolys)
                .setColor(0xff3d78d6)
                .setContentTitle(title)
                .setContentText(text)
                .setOnlyAlertOnce(true)
                .setOngoing(ongoing);
        if (total > 0) b.setProgress(total, done, false);
        return b.build();
    }
}
