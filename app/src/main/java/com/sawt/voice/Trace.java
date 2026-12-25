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

    /** Type, message, cause chain and the first frames, so a failure can be fixed from the log alone. */
    public static String describe(Throwable t) {
        if (t == null) return "null";
        StringBuilder sb = new StringBuilder();
        Throwable cur = t;
        int depth = 0;
        while (cur != null && depth < 5) {
            if (depth > 0) sb.append(" <- caused by ");
            sb.append(cur.getClass().getName()).append(": ").append(cur.getMessage());
            cur = cur.getCause();
            depth++;
        }
        StackTraceElement[] st = t.getStackTrace();
        sb.append(" at ");
        for (int i = 0; i < st.length && i < 6; i++) {
            if (i > 0) sb.append(" | ");
            sb.append(st[i].toString());
        }
        return sb.toString();
    }

    public static void log(Context c, String line) {
        try {
            File f = new File(c.getFilesDir(), "trace.log");
            FileWriter w = new FileWriter(f, true);
            w.write(F.format(new Date()) + "  " + line + "\n");
            w.close();
        } catch (Exception ignored) { }
    }
}
