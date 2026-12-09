package app.kumolys.cloud;

import android.app.job.JobParameters;
import android.app.job.JobService;

import org.json.JSONArray;
import org.json.JSONObject;

/** Relève des notifications non lues (toutes les 15 minutes, et en secours de la connexion). */
public final class NotifyJob extends JobService {
    private volatile Thread worker;

    @Override
    public boolean onStartJob(JobParameters params) {
        worker = new Thread(() -> {
            poll(this);
            jobFinished(params, false);
        });
        worker.start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        Thread t = worker;
        if (t != null) t.interrupt();
        return true;
    }

    /** Montre les notifications plus récentes que la dernière déjà vue, pour chaque serveur. */
    static void poll(android.content.Context ctx) {
        Prefs p = new Prefs(ctx);
        if (Prefs.NOTIF_OFF.equals(p.notifMode())) return;
        for (Prefs.Server s : p.servers()) {
            String token = p.token(s.origin);
            if (token == null) continue;
            try {
                JSONArray items = new Api(s.origin, token).unreadNotifications();
                deliver(ctx, p, s.origin, items);
            } catch (Api.Failure f) {
                if (f.status == 401) p.setToken(s.origin, null); // appareil révoqué
            } catch (Exception ignored) {
                // hors connexion : prochaine relève
            }
        }
    }

    static void deliver(android.content.Context ctx, Prefs p, String origin, JSONArray items) {
        if (items == null) return;
        long last = p.lastNotif(origin);
        long max = last;
        // Du plus ancien au plus récent.
        for (int i = items.length() - 1; i >= 0; i--) {
            JSONObject it = items.optJSONObject(i);
            if (it == null) continue;
            long id = it.optLong("id", -1);
            if (id > max) max = id;
            // Premier relevé : on ne ressort pas les anciennes notifications.
            if (last >= 0 && id > last && !MainActivity.isShowing(origin)) Notifier.show(ctx, origin, it);
        }
        p.setLastNotif(origin, Math.max(max, 0));
    }
}
