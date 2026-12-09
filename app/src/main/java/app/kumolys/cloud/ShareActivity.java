package app.kumolys.cloud;

import android.content.ClipData;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Cible de la feuille « Partager » d'Android : « Kumolys · Fichiers » (choix du dossier puis
 * envoi) et « Kumolys · Mail » (nouveau message avec les fichiers en pièces jointes).
 */
public final class ShareActivity extends PageActivity {
    static final String MAIL_DIR = "mail-share";
    private static final long MAIL_MAX = 25L * 1024 * 1024;

    private final List<Shared> items = new ArrayList<>();

    static final class Shared {
        final Uri uri;
        final String name;
        final long size;
        final String mime;

        Shared(Uri uri, String name, long size, String mime) {
            this.uri = uri;
            this.name = name;
            this.size = size;
            this.mime = mime;
        }
    }

    @Override
    String page() {
        return "share";
    }

    private boolean toMail() {
        return getComponentName().getClassName().endsWith("ShareToMail");
    }

    @Override
    protected void onCreate(Bundle state) {
        collect(getIntent());
        if (new Prefs(this).current() == null) {
            super.onCreate(state);
            startActivity(new Intent(this, PageActivity.class).putExtra(EXTRA_PAGE, "welcome"));
            finish();
            return;
        }
        if (toMail()) {
            super.onCreate(state);
            web.setVisibility(android.view.View.INVISIBLE);
            sendToMail();
            return;
        }
        super.onCreate(state);
    }

    @SuppressWarnings("deprecation")
    private void collect(Intent intent) {
        List<Uri> uris = new ArrayList<>();
        ClipData clip = intent.getClipData();
        if (clip != null)
            for (int i = 0; i < clip.getItemCount(); i++)
                if (clip.getItemAt(i).getUri() != null) uris.add(clip.getItemAt(i).getUri());
        if (uris.isEmpty()) {
            if (Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
                ArrayList<Uri> list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (list != null) uris.addAll(list);
            } else {
                Uri u = intent.getParcelableExtra(Intent.EXTRA_STREAM);
                if (u != null) uris.add(u);
            }
        }
        for (Uri u : uris) {
            if ("file".equals(u.getScheme())) continue; // jamais les fichiers privés de l'app
            String name = null;
            long size = -1;
            try (Cursor c = getContentResolver().query(u,
                    new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
                if (c != null && c.moveToFirst()) {
                    name = c.getString(0);
                    if (!c.isNull(1)) size = c.getLong(1);
                }
            } catch (RuntimeException ignored) {
                // fournisseur sans métadonnées
            }
            if (name == null) name = u.getLastPathSegment() == null ? "fichier" : u.getLastPathSegment();
            String mime = getContentResolver().getType(u);
            items.add(new Shared(u, Saver.safeName(name), size, mime == null ? "application/octet-stream" : mime));
        }
        // Texte ou lien partagé : un fichier texte.
        CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
        if (items.isEmpty() && text != null && text.length() > 0) {
            try {
                File dir = new File(getCacheDir(), "share-text");
                MainActivity.deleteTree(dir);
                if (!dir.mkdirs()) throw new IOException();
                String subject = intent.getStringExtra(Intent.EXTRA_SUBJECT);
                File f = new File(dir, Saver.safeName(subject == null || subject.isEmpty()
                        ? getString(R.string.shared_text_name) : subject) + ".txt");
                try (OutputStream out = new FileOutputStream(f)) {
                    out.write(text.toString().getBytes(StandardCharsets.UTF_8));
                }
                items.add(new Shared(OpenProvider.uriFor(this, f), f.getName(), f.length(), "text/plain"));
            } catch (IOException ignored) {
                // rien à envoyer
            }
        }
    }

    @Override
    void extraState(JSONObject o) throws JSONException {
        JSONArray a = new JSONArray();
        for (Shared s : items)
            a.put(new JSONObject().put("name", s.name).put("size", s.size).put("mime", s.mime));
        o.put("shared", a);
    }

    @Override
    void sendShared(String origin, String space, String path, String conflict) {
        if (items.isEmpty() || !prefs.has(origin)) {
            finish();
            return;
        }
        ArrayList<Uri> uris = new ArrayList<>();
        for (Shared s : items) uris.add(s.uri);
        Intent i = new Intent(this, UploadService.class)
                .putExtra(UploadService.EXTRA_ORIGIN, origin)
                .putExtra(UploadService.EXTRA_SPACE, space)
                .putExtra(UploadService.EXTRA_PATH, path)
                .putExtra(UploadService.EXTRA_CONFLICT, conflict)
                .putParcelableArrayListExtra(UploadService.EXTRA_URIS, uris)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        ClipData clip = ClipData.newRawUri("", uris.get(0));
        for (int k = 1; k < uris.size(); k++) clip.addItem(new ClipData.Item(uris.get(k)));
        i.setClipData(clip);
        startForegroundService(i);
        Toast.makeText(this, getResources().getQuantityString(R.plurals.upload_started, items.size(),
                items.size()), Toast.LENGTH_SHORT).show();
        finish();
    }

    /** Pièces jointes lues ici (25 Mo au plus), remises à Mail par la fenêtre principale. */
    private void sendToMail() {
        new Thread(() -> {
            try {
                JSONArray list = new JSONArray();
                long total = 0;
                for (Shared s : items) {
                    byte[] data = readAll(s.uri, MAIL_MAX - total);
                    total += data.length;
                    list.put(new JSONObject().put("name", s.name).put("contentType", s.mime)
                            .put("base64", Base64.encodeToString(data, Base64.NO_WRAP)).put("size", data.length));
                }
                File dir = new File(getCacheDir(), MAIL_DIR);
                if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException();
                File f = File.createTempFile("mail", ".json", dir);
                try (OutputStream out = new FileOutputStream(f)) {
                    out.write(list.toString().getBytes(StandardCharsets.UTF_8));
                }
                main.post(() -> {
                    startActivity(new Intent(this, MainActivity.class)
                            .putExtra(MainActivity.EXTRA_MAIL_SHARE, f.getPath())
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP));
                    finish();
                });
            } catch (TooBig e) {
                main.post(() -> {
                    Toast.makeText(this, R.string.mail_too_big, Toast.LENGTH_LONG).show();
                    finish();
                });
            } catch (Exception e) {
                main.post(() -> {
                    Toast.makeText(this, R.string.share_failed, Toast.LENGTH_LONG).show();
                    finish();
                });
            }
        }).start();
    }

    private static final class TooBig extends IOException {}

    private byte[] readAll(Uri u, long max) throws IOException {
        try (InputStream in = getContentResolver().openInputStream(u)) {
            if (in == null) throw new IOException();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[64 << 10];
            int n;
            while ((n = in.read(b)) > 0) {
                out.write(b, 0, n);
                if (out.size() > max) throw new TooBig();
            }
            return out.toByteArray();
        }
    }
}
