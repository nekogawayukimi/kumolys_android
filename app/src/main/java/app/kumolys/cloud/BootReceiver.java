package app.kumolys.cloud;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Après un redémarrage ou une mise à jour de l'app : notifications et photos reprennent. */
public final class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        String a = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(a) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) return;
        Prefs p = new Prefs(ctx);
        Background.sync(ctx, false);
        if (Prefs.NOTIF_INSTANT.equals(p.notifMode()) && Background.anyToken(p)) NotifyService.start(ctx);
    }
}
