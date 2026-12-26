package com.sawt.voice;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;

/** Checks the published version file, downloads the new APK with resume, verifies it, then installs. */
public final class Updater {

    /** Where the app reads the published version from. Public, no account, no token. */
    public static final String VERSION_URL = "https://raw.githubusercontent.com/hasan-bl/sawt/main/version.json";

    public interface Progress {
        void say(String text);
        void percent(int percent);
        void done(boolean ok, String message);
    }

    private static volatile boolean busy;
    public static boolean busy() { return busy; }

    public static File apkFile(Context c) { return new File(c.getFilesDir(), "update.apk"); }

    public static void check(final Context c, final Progress p) {
        if (!Net.allowed(c)) {
            p.done(false, "هذه النسخة بلا إنترنت، ما تقدر تفحص التحديث. افتح صفحة الإصدارات من المتصفح.");
            return;
        }
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    Trace.log(c, "update: checking " + VERSION_URL);
                    String body = fetch(VERSION_URL, 20000);
                    java.util.Map<String, Object> o = Json.obj(Json.parse(body));
                    int code = (int) Double.parseDouble(String.valueOf(o.get("versionCode")));
                    String name = Json.str(o, "versionName", "?");
                    String url = Json.str(o, "url", "");
                    String sha = Json.str(o, "sha256", "");
                    long size = (long) Double.parseDouble(String.valueOf(o.get("size")));
                    int mine = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
                    Trace.log(c, "update: published=" + code + " " + name + " mine=" + mine + " url=" + url);
                    if (code <= mine) { p.done(false, "أنت على أحدث نسخة، " + name); return; }
                    if (url.isEmpty() || sha.isEmpty()) { p.done(false, "ملف الإصدار ناقص، ما بقدر أحدّث"); return; }
                    p.say("في نسخة جديدة " + name + "، حجمها " + (size / 1048576) + " ميغا. بلشت أنزّلها.");
                    download(c, url, sha, size, p);
                } catch (Throwable t) {
                    Trace.log(c, "update check failed: " + Trace.describe(t));
                    p.done(false, "ما قدرت أفحص التحديث: " + t.getClass().getSimpleName()
                            + (t.getMessage() == null ? "" : ": " + t.getMessage()));
                }
            }
        }, "update-check").start();
    }

    private static void download(Context c, String url, String sha, long size, Progress p) throws Exception {
        if (busy) { p.done(false, "في تنزيل شغال"); return; }
        busy = true;
        try {
            File target = apkFile(c);
            long have = target.exists() ? target.length() : 0;
            if (have > size) { target.delete(); have = 0; }
            if (have == size && sha.equals(ModelDownload.sha256(target))) { install(c, p); return; }
            Trace.log(c, "update: download start at " + have + " of " + size);
            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(20000);
            conn.setReadTimeout(30000);
            conn.setInstanceFollowRedirects(true);
            if (have > 0) conn.setRequestProperty("Range", "bytes=" + have + "-");
            int code = conn.getResponseCode();
            if (code != 200 && code != 206) throw new IOException("HTTP " + code);
            if (code == 200) have = 0;
            InputStream in = conn.getInputStream();
            RandomAccessFile out = new RandomAccessFile(target, "rw");
            out.seek(have);
            byte[] buf = new byte[65536];
            long done = have;
            int last = -1;
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                done += n;
                int pct = (int) (done * 100 / size);
                if (pct / 10 != last / 10) { last = pct; p.percent(pct); }
            }
            out.close();
            in.close();
            conn.disconnect();
            Trace.log(c, "update: downloaded " + done + " of " + size);
            if (done < size) throw new IOException("نزل " + done + " من " + size);
            String got = ModelDownload.sha256(target);
            Trace.log(c, "update: sha256=" + got);
            if (!sha.equals(got)) {
                target.delete();
                throw new Exception("بصمة الملف ما تطابقت، حذفته. جرّب مرة ثانية.");
            }
            install(c, p);
        } finally {
            busy = false;
        }
    }

    private static void install(Context c, Progress p) {
        try {
            if (Build.VERSION.SDK_INT >= 26 && !c.getPackageManager().canRequestPackageInstalls()) {
                Trace.log(c, "update: install permission missing");
                p.done(false, "لازم تسمح بالتركيب من هذا المصدر. رح أفتح الشاشة، فعّل السماح ثم ارجع واضغط تحقق من التحديث.");
                Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(i);
                return;
            }
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(TraceProvider.updateUri(), "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            c.startActivity(i);
            Trace.log(c, "update: installer opened");
            p.done(true, "فتحت المثبّت، كمّل التثبيت");
        } catch (Throwable t) {
            Trace.log(c, "update install failed: " + Trace.describe(t));
            p.done(false, "ما قدرت أفتح المثبّت: " + t.getClass().getSimpleName());
        }
    }

    private static String fetch(String url, int timeout) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(timeout);
        conn.setReadTimeout(timeout);
        conn.setInstanceFollowRedirects(true);
        int code = conn.getResponseCode();
        if (code != 200) throw new IOException("HTTP " + code);
        InputStream in = conn.getInputStream();
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) out.write(b, 0, n);
        in.close();
        conn.disconnect();
        return out.toString("UTF-8");
    }
}
