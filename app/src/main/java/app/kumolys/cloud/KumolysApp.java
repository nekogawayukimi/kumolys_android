package app.kumolys.cloud;

import android.app.Application;

/** Au démarrage du processus : canaux de notification et tâches de fond à jour. */
public final class KumolysApp extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        Notifier.createChannels(this);
        Background.sync(this, false);
    }
}
