package app.kumolys.cloud;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Bouton « Marquer comme lu » d'une notification. */
public final class NotifActionReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (!Notifier.ACTION_READ.equals(intent.getAction())) return;
        String origin = intent.getStringExtra(Notifier.EXTRA_ORIGIN);
        long id = intent.getLongExtra(Notifier.EXTRA_NOTIF, -1);
        if (origin == null || id < 0) return;
        Notifier.cancel(ctx, origin, id);
        PendingResult pending = goAsync();
        new Thread(() -> {
            try {
                String token = new Prefs(ctx).token(origin);
                if (token != null) new Api(origin, token).markRead(id);
            } catch (Exception ignored) {
                // hors connexion : elle restera non lue dans Kumolys
            } finally {
                pending.finish();
            }
        }).start();
    }
}
