package com.sawt.voice;

import android.content.Context;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Puts the Vosk model into app storage, either from the bundled asset or from a downloaded zip. */
public final class ModelPack {

    public static final String MODEL_SHA = "763dfd07b861abba1adee14b1e9da19ba5afb9532bc777dbcb3c840f1dcfff7c";
    public static final long MODEL_ZIP_BYTES = 333237810L;
    public static final String MODEL_URL = "https://alphacephei.com/vosk/models/vosk-model-ar-mgb2-0.4.zip";

    public interface Progress { void say(String text); }

    public static File dir(Context c) { return new File(c.getFilesDir(), "model-ar"); }

    public static boolean ready(Context c) {
        File d = dir(c);
        return new File(d, ".ok").exists()
                && new File(d, "am/final.mdl").exists()
                && new File(d, "graph/HCLr.fst").exists();
    }

    /** From the APK asset, used by the full offline build. */
    public static File ensure(Context c, Progress p) throws Exception {
        if (ready(c)) return dir(c);
        InputStream raw;
        try {
            raw = c.getAssets().open("model-ar.zip");
        } catch (Exception e) {
            throw new Exception("النموذج غير مضمّن في هذه النسخة ولم يكن مفكوكاً من قبل");
        }
        if (p != null) p.say("أفكّ نموذج اللغة، مرة واحدة فقط، قد يأخذ دقيقة.");
        return unpack(raw, c);
    }

    /** From a zip already on disk, used by the download build. */
    public static File ensureFromZip(Context c, File zip, Progress p) throws Exception {
        if (ready(c)) return dir(c);
        if (p != null) p.say("أفكّ نموذج اللغة، مرة واحدة فقط، قد يأخذ دقيقة.");
        FileInputStream in = new FileInputStream(zip);
        try { return unpack(in, c); } finally { try { in.close(); } catch (Exception ignored) { } }
    }

    private static File unpack(InputStream raw, Context c) throws Exception {
        File dir = dir(c);
        File stamp = new File(dir, ".ok");
        stamp.delete();
        dir.mkdirs();
        ZipInputStream z = new ZipInputStream(raw);
        byte[] buf = new byte[65536];
        ZipEntry e;
        while ((e = z.getNextEntry()) != null) {
            String name = e.getName();
            int slash = name.indexOf('/');
            if (slash >= 0) name = name.substring(slash + 1);
            if (name.isEmpty()) continue;
            File out = new File(dir, name);
            if (e.isDirectory()) { out.mkdirs(); continue; }
            out.getParentFile().mkdirs();
            FileOutputStream o = new FileOutputStream(out);
            int n;
            while ((n = z.read(buf)) > 0) o.write(buf, 0, n);
            o.close();
            z.closeEntry();
        }
        z.close();
        if (!new File(dir, "am/final.mdl").exists()) throw new Exception("النموذج المفكوك ناقص");
        stamp.createNewFile();
        return dir;
    }
}
