package com.sawt.voice;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/** Downloads the Vosk model once, resuming where it stopped, checking the hash before use. */
public final class ModelDownload {

    public interface Progress {
        void onProgress(int percent, long bytes, long total);
        void onDone(boolean ok, String message);
    }

    private static volatile boolean running;

    public static boolean running() { return running; }

    public static File zipFile(Context c) { return new File(c.getFilesDir(), "model-download.zip"); }

    public static void start(final Context c, final Progress p) {
        if (running) { p.onDone(false, "التنزيل شغال"); return; }
        running = true;
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    download(c, p);
                } catch (Throwable t) {
                    Trace.log(c, "model download failed: " + Trace.describe(t));
                    p.onDone(false, "انقطع التنزيل: " + t.getClass().getSimpleName()
                            + (t.getMessage() == null ? "" : ": " + t.getMessage()) + ". أعد المحاولة وسيكمل من حيث توقف.");
                } finally {
                    running = false;
                }
            }
        }, "model-download").start();
    }

    private static void download(Context c, Progress p) throws Exception {
        File target = zipFile(c);
        long have = target.exists() ? target.length() : 0;
        if (have > ModelPack.MODEL_ZIP_BYTES) { target.delete(); have = 0; }
        if (have == ModelPack.MODEL_ZIP_BYTES) {
            finish(c, target, p);
            return;
        }
        Trace.log(c, "download start at " + have + " of " + ModelPack.MODEL_ZIP_BYTES);
        HttpURLConnection conn = (HttpURLConnection) new URL(ModelPack.MODEL_URL).openConnection();
        conn.setConnectTimeout(20000);
        conn.setReadTimeout(30000);
        if (have > 0) conn.setRequestProperty("Range", "bytes=" + have + "-");
        int code = conn.getResponseCode();
        if (code != 200 && code != 206) throw new IOException("HTTP " + code);
        if (code == 200) have = 0; // server ignored the range, start over
        long total = ModelPack.MODEL_ZIP_BYTES;
        InputStream in = conn.getInputStream();
        RandomAccessFile out = new RandomAccessFile(target, "rw");
        out.seek(have);
        byte[] buf = new byte[65536];
        long done = have;
        int lastPercent = -1;
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            done += n;
            int percent = (int) (done * 100 / total);
            if (percent / 10 != lastPercent / 10) {
                lastPercent = percent;
                p.onProgress(percent, done, total);
            }
        }
        out.close();
        in.close();
        conn.disconnect();
        Trace.log(c, "download finished at " + done);
        if (done < total) throw new IOException("نزل " + done + " من " + total);
        finish(c, target, p);
    }

    private static void finish(Context c, File target, Progress p) throws Exception {
        p.onProgress(100, ModelPack.MODEL_ZIP_BYTES, ModelPack.MODEL_ZIP_BYTES);
        String sha = sha256(target);
        Trace.log(c, "download sha256=" + sha);
        if (!ModelPack.MODEL_SHA.equals(sha)) {
            target.delete();
            throw new Exception("بصمة الملف ما تطابقت، حذفته. أعد التنزيل.");
        }
        ModelPack.ensureFromZip(c, target, new ModelPack.Progress() {
            @Override public void say(String text) { VoiceService.sayFromAsr(text); }
        });
        target.delete();
        p.onDone(true, "النموذج جاهز");
    }

    static String sha256(File f) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        InputStream in = new java.io.FileInputStream(f);
        byte[] buf = new byte[65536];
        int n;
        while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
        in.close();
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}
