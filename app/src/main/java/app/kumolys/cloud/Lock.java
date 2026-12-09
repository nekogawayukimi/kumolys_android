package app.kumolys.cloud;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Intent;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.SystemClock;

/**
 * Verrouillage par empreinte, visage ou code du téléphone : à l'ouverture et après 5 minutes en
 * arrière-plan. Commun à toutes les fenêtres de l'app.
 */
final class Lock {
    static final int REQ_CONFIRM = 4100;
    private static final long GRACE_MS = 5 * 60_000L;

    private static long unlockedAt = 0;
    private static long hiddenAt = 0;

    private Lock() {}

    interface Result {
        void done(boolean ok);
    }

    static void hidden() {
        if (unlockedAt > 0) hiddenAt = SystemClock.elapsedRealtime();
    }

    static boolean needed(Activity a) {
        if (!new Prefs(a).lock()) return false;
        if (unlockedAt == 0) return true;
        return hiddenAt > 0 && SystemClock.elapsedRealtime() - hiddenAt > GRACE_MS;
    }

    static void markUnlocked() {
        unlockedAt = SystemClock.elapsedRealtime();
        hiddenAt = 0;
    }

    /** Le téléphone a-t-il un code, un schéma ou une empreinte ? */
    static boolean available(Activity a) {
        return a.getSystemService(KeyguardManager.class).isDeviceSecure();
    }

    /** Demande l'empreinte ou le code ; sous Android 10, par l'écran de confirmation du système. */
    static void authenticate(Activity a, Result result) {
        if (!available(a)) {
            result.done(false);
            return;
        }
        if (Build.VERSION.SDK_INT >= 30) {
            BiometricPrompt prompt = new BiometricPrompt.Builder(a)
                    .setTitle(a.getString(R.string.lock_title))
                    .setSubtitle(a.getString(R.string.lock_subtitle))
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK
                            | BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                    .build();
            prompt.authenticate(new CancellationSignal(), a.getMainExecutor(),
                    new BiometricPrompt.AuthenticationCallback() {
                        @Override
                        public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
                            markUnlocked();
                            result.done(true);
                        }

                        @Override
                        public void onAuthenticationError(int code, CharSequence msg) {
                            result.done(false);
                        }
                    });
        } else {
            pending = result;
            @SuppressWarnings("deprecation")
            Intent i = a.getSystemService(KeyguardManager.class).createConfirmDeviceCredentialIntent(
                    a.getString(R.string.lock_title), a.getString(R.string.lock_subtitle));
            if (i == null) {
                markUnlocked();
                result.done(true);
            } else {
                a.startActivityForResult(i, REQ_CONFIRM);
            }
        }
    }

    private static Result pending;

    /** À appeler depuis onActivityResult (Android 8 à 10). */
    static boolean onResult(int requestCode, int resultCode) {
        if (requestCode != REQ_CONFIRM) return false;
        Result r = pending;
        pending = null;
        boolean ok = resultCode == Activity.RESULT_OK;
        if (ok) markUnlocked();
        if (r != null) r.done(ok);
        return true;
    }
}
