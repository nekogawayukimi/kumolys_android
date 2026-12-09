package app.kumolys.cloud;

import android.Manifest;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;

import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/** Photos et vidéos du téléphone (MediaStore) à envoyer dans Kumolys. */
final class Photos {
    private Photos() {}

    static String[] permissions() {
        if (Build.VERSION.SDK_INT >= 33)
            return new String[]{Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO,
                    Manifest.permission.ACCESS_MEDIA_LOCATION};
        if (Build.VERSION.SDK_INT >= 29)
            return new String[]{Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.ACCESS_MEDIA_LOCATION};
        return new String[]{Manifest.permission.READ_EXTERNAL_STORAGE};
    }

    static boolean allowed(Context ctx) {
        String p = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_IMAGES
                : Manifest.permission.READ_EXTERNAL_STORAGE;
        return ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    /** Une photo ou une vidéo à envoyer. */
    static final class Item {
        final Uri uri;
        final long id;
        final String name;
        final long size;
        final long added;
        final long taken;

        Item(Uri uri, long id, String name, long size, long added, long taken) {
            this.uri = uri;
            this.id = id;
            this.name = name;
            this.size = size;
            this.added = added;
            this.taken = taken;
        }
    }

    private static Uri collection(boolean video) {
        if (Build.VERSION.SDK_INT >= 29)
            return video ? MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
                    : MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL);
        return video ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
    }

    static List<String> buckets(Context ctx) {
        Set<String> out = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        if (!allowed(ctx)) return new ArrayList<>(out);
        for (boolean video : new boolean[]{false, true}) {
            try (Cursor c = ctx.getContentResolver().query(collection(video),
                    new String[]{MediaStore.MediaColumns.BUCKET_DISPLAY_NAME}, null, null, null)) {
                if (c == null) continue;
                while (c.moveToNext()) {
                    String b = c.getString(0);
                    if (b != null && !b.isEmpty()) out.add(b);
                }
            } catch (RuntimeException ignored) {
                // stockage indisponible
            }
        }
        return new ArrayList<>(out);
    }

    /** Ce qui reste à envoyer, du plus ancien au plus récent. */
    static List<Item> pending(Context ctx, Prefs p, int max) {
        List<Item> out = new ArrayList<>();
        if (!allowed(ctx)) return out;
        long since = p.photoSince();
        long doneAdded = p.photoDoneAdded();
        long doneId = p.photoDoneId();
        List<String> buckets = p.photoBuckets();
        for (boolean video : new boolean[]{false, true}) {
            Uri coll = collection(video);
            String[] cols = {MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_ADDED,
                    MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
                    video ? MediaStore.Video.Media.DATE_TAKEN : MediaStore.Images.Media.DATE_TAKEN};
            String sel = MediaStore.MediaColumns.DATE_ADDED + " >= ? AND (" + MediaStore.MediaColumns.DATE_ADDED
                    + " > ? OR (" + MediaStore.MediaColumns.DATE_ADDED + " = ? AND " + MediaStore.MediaColumns._ID + " > ?))";
            if (Build.VERSION.SDK_INT >= 29) sel += " AND " + MediaStore.MediaColumns.IS_PENDING + " = 0";
            String[] args = {String.valueOf(since), String.valueOf(doneAdded), String.valueOf(doneAdded),
                    String.valueOf(doneId)};
            try (Cursor c = ctx.getContentResolver().query(coll, cols, sel, args,
                    MediaStore.MediaColumns.DATE_ADDED + " ASC, " + MediaStore.MediaColumns._ID + " ASC")) {
                if (c == null) continue;
                while (c.moveToNext() && out.size() < max * 2) {
                    String bucket = c.getString(4);
                    if (!buckets.isEmpty() && (bucket == null || !buckets.contains(bucket))) continue;
                    long id = c.getLong(0);
                    out.add(new Item(ContentUris.withAppendedId(coll, id), id, c.getString(1), c.getLong(2),
                            c.getLong(3), c.isNull(5) ? c.getLong(3) * 1000 : c.getLong(5)));
                }
            } catch (RuntimeException ignored) {
                // stockage indisponible
            }
        }
        out.sort((a, b) -> a.added != b.added ? Long.compare(a.added, b.added) : Long.compare(a.id, b.id));
        return out.size() > max ? out.subList(0, max) : out;
    }

    /** Dossier d'arrivée : « …/2026/12-Décembre » si le rangement par mois est choisi. */
    static String folderFor(Prefs p, Item it) {
        String base = p.photoPath().replaceAll("/+$", "");
        if (base.isEmpty()) base = "/";
        if (!p.photoByMonth()) return base;
        Date d = new Date(it.taken > 0 ? it.taken : it.added * 1000);
        String month = new SimpleDateFormat("LLLL", Locale.getDefault()).format(d);
        if (!month.isEmpty()) month = month.substring(0, 1).toUpperCase(Locale.getDefault()) + month.substring(1);
        String num = new SimpleDateFormat("yyyy/MM", Locale.ROOT).format(d);
        return (base.equals("/") ? "" : base) + "/" + num + "-" + Saver.safeName(month);
    }

    static JSONObject status(Context ctx) throws JSONException {
        Prefs p = new Prefs(ctx);
        int pending = p.photosEnabled() ? pending(ctx, p, 10_000).size() : 0;
        return new JSONObject().put("pending", pending).put("running", PhotoJob.running)
                .put("done", PhotoJob.doneCount).put("total", PhotoJob.totalCount)
                .put("lastFull", p.photoLastFull());
    }
}
