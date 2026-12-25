package com.sawt.voice;

import android.content.Context;
import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** One line per utterance, so a bad recognition can be inspected and the heuristics tuned later. */
public final class Trace {
    private static final SimpleDateFormat F = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US);

    public static void log(Context c, String line) {
        try {
            File f = new File(c.getFilesDir(), "trace.log");
            FileWriter w = new FileWriter(f, true);
            w.write(F.format(new Date()) + "  " + line + "\n");
            w.close();
        } catch (Exception ignored) { }
    }
}
