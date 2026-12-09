# Kumolys pour Android

L'app Android de [Kumolys](https://github.com/nekogawayukimi/kumolys), le cloud : elle ouvre
l'interface tactile de votre instance (toujours à jour avec le serveur) et y ajoute ce qu'un
navigateur ne sait pas faire.

- **Connexion** à n'importe quelle instance (adresse ou code QR de Réglages › Appareils
  connectés), connexion unique de l'instance comprise. Plusieurs instances possibles.
- **Notifications sans Google** : instantanées (service au premier plan), toutes les 15 minutes,
  ou désactivées. Canaux séparés : Mail, Cal, Fichiers, mentions, autres.
- **Partager vers Kumolys** depuis n'importe quelle app : dans Fichiers (choix du dossier) ou en
  pièces jointes d'un nouveau message Mail.
- **Ouvrir avec** une app du téléphone, **Enregistrer sur le téléphone**, **Envoyer vers** une app.
- **Envoi automatique des photos** (désactivé par défaut) : dossiers à suivre, Wi-Fi seulement,
  en charge seulement, rangement par mois.
- **Verrouillage** par empreinte ou code du téléphone, raccourcis de l'écran d'accueil, tablette,
  écran hors connexion, 15 langues.

Le téléphone apparaît dans Réglages › Appareils connectés de Kumolys, d'où on peut le
déconnecter. Il faut une instance Kumolys de version postérieure à la 1.1.0.

## Installer

Téléchargez l'APK dans les [versions](../../releases) puis ouvrez-la sur le téléphone
(Paramètres › Sécurité › Installer des applis inconnues). Android 8 ou plus récent.

## Construire

Java 21 et le SDK Android (API 37) :

```sh
./gradlew assembleDebug                      # app/build/outputs/apk/debug/
node scripts/android-key.mjs restore <copie.json> .   # clé de signature (phrase secrète)
./gradlew assembleRelease                    # APK signée
```

L'APK est signée avec la même clé que Kumolys Substation pour Android. La CI
(`.github/workflows/android.yml`) la construit, l'essaie dans un émulateur téléphone et tablette
face à une instance factice (`scripts/fake-server.mjs`) et publie les captures sur la branche
`ci/android-captures`. Secrets : `KUMOLYS_ANDROID_KEY_BACKUP` et
`KUMOLYS_ANDROID_KEY_PASSPHRASE`.

## Licence

AGPL-3.0-only. « Kumolys » et son logo sont des marques protégées.
