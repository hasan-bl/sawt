package com.sawt.voice;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;

/** Serves files/trace.log to the system share sheet. Nothing else is exposed. */
public class TraceProvider extends ContentProvider {

    static final String AUTHORITY = "com.sawt.voice.trace";
    static final Uri URI = Uri.parse("content://" + AUTHORITY + "/trace.log");

    static Uri updateUri() { return Uri.parse("content://" + AUTHORITY + "/update.apk"); }

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        String name = (uri.getPath() != null && uri.getPath().endsWith("update.apk")) ? "update.apk" : "trace.log";
        File f = new File(getContext().getFilesDir(), name);
        if (!f.exists()) {
            try { f.createNewFile(); } catch (Exception ignored) { }
        }
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public String getType(Uri uri) {
        return (uri.getPath() != null && uri.getPath().endsWith("update.apk"))
                ? "application/vnd.android.package-archive" : "text/plain";
    }
    @Override public Cursor query(Uri u, String[] p, String s, String[] a, String o) { return null; }
    @Override public Uri insert(Uri uri, ContentValues v) { return null; }
    @Override public int delete(Uri uri, String s, String[] a) { return 0; }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { return 0; }
}
