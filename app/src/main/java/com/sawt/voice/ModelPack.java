package com.sawt.voice;

import android.content.Context;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Unpacks the bundled Vosk model once, from assets into the app's private files. */
public final class ModelPack {
    public static File ensure(Context c, Progress p) throws Exception {
        File dir = new File(c.getFilesDir(), "model-ar");
        File stamp = new File(dir, ".ok");
        if (stamp.exists()) return dir;
        dir.mkdirs();
        java.io.InputStream raw;
        try {
            raw = c.getAssets().open("model-ar.zip");
        } catch (Exception e) {
            throw new Exception("النموذج غير مضمّن في هذه النسخة ولم يكن مفكوكاً من قبل");
        }
        if (p != null) p.say("أفكّ نموذج اللغة، مرة واحدة فقط، قد يأخذ دقيقة.");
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
        stamp.createNewFile();
        return dir;
    }

    public interface Progress { void say(String text); }
}
