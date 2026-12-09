package app.kumolys.cloud;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/**
 * Prête aux autres apps (« Ouvrir avec », « Envoyer vers ») les fichiers de Kumolys téléchargés
 * dans le cache, en lecture seule et seulement avec la permission donnée par l'intent.
 */
public final class OpenProvider extends ContentProvider {
    static final String DIR = "open";

    static String authority(Context ctx) {
        return ctx.getPackageName() + ".open";
    }

    static File root(Context ctx) {
        return new File(ctx.getCacheDir(), DIR);
    }

    /** content://<paquet>.open/<dossier>/<nom> pour un fichier de root(). */
    static Uri uriFor(Context ctx, File f) throws IOException {
        String base = root(ctx).getCanonicalPath() + File.separator;
        String path = f.getCanonicalPath();
        if (!path.startsWith(base)) throw new IOException("hors du cache");
        Uri.Builder b = new Uri.Builder().scheme("content").authority(authority(ctx));
        for (String part : path.substring(base.length()).split(File.separator)) b.appendPath(part);
        return b.build();
    }

    private File fileFor(Uri uri) throws FileNotFoundException {
        try {
            File base = root(getContext()).getCanonicalFile();
            File f = base;
            for (String part : uri.getPathSegments()) f = new File(f, part);
            f = f.getCanonicalFile();
            if (!f.getPath().startsWith(base.getPath() + File.separator) || !f.isFile())
                throw new FileNotFoundException(uri.toString());
            return f;
        } catch (IOException e) {
            throw new FileNotFoundException(uri.toString());
        }
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new SecurityException("lecture seule");
        return ParcelFileDescriptor.open(fileFor(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sort) {
        File f;
        try {
            f = fileFor(uri);
        } catch (FileNotFoundException e) {
            return null;
        }
        String[] cols = projection == null
                ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
        MatrixCursor c = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = f.getName();
            else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = f.length();
        }
        c.addRow(row);
        return c;
    }

    @Override
    public String getType(Uri uri) {
        String name = uri.getLastPathSegment();
        int dot = name == null ? -1 : name.lastIndexOf('.');
        String mime = dot < 0 ? null
                : MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase());
        return mime == null ? "application/octet-stream" : mime;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri uri, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
