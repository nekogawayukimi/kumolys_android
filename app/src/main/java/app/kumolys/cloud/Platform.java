package app.kumolys.cloud;

import android.os.Build;

/** Nom et version de l'app et du téléphone, tels qu'annoncés à Kumolys. */
final class Platform {
    private Platform() {}

    static String version() {
        return BuildConfig.VERSION_NAME;
    }

    /** Ajouté à l'agent utilisateur de la WebView et des appels de l'app. */
    static String uaToken() {
        return "KumolysAndroid/" + BuildConfig.VERSION_NAME;
    }

    static String userAgent() {
        return uaToken() + " (Android " + Build.VERSION.RELEASE + "; " + deviceName() + ")";
    }

    /** « Pixel 8 », « Samsung Galaxy S24 »… : nom montré dans Réglages › Appareils connectés. */
    static String deviceName() {
        String maker = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.trim();
        String model = Build.MODEL == null ? "" : Build.MODEL.trim();
        if (model.isEmpty()) return "Android";
        if (maker.isEmpty() || model.toLowerCase().startsWith(maker.toLowerCase())) return model;
        return Character.toUpperCase(maker.charAt(0)) + maker.substring(1) + " " + model;
    }

    static String osName() {
        return "Android " + Build.VERSION.RELEASE;
    }
}
