package com.sawt.voice;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileWriter;

/** Setup screen. Everything here is a normal, focusable control so his screen reader reads it. */
public class MainActivity extends Activity {

    private LinearLayout root;
    private TextView status;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView scroll = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(48, 48, 48, 48);
        scroll.addView(root);
        setContentView(scroll);

        TextView title = new TextView(this);
        title.setText(getString(R.string.app_name));
        title.setTextSize(28);
        root.addView(title);

        TextView about = new TextView(this);
        about.setTextSize(18);
        about.setText(Net.allowed(this)
                ? "نسخة التنزيل: النموذج يُنزَّل مرة واحدة"
                : "نسخة كاملة: النموذج داخل التطبيق، بلا إنترنت");
        root.addView(about);

        status = new TextView(this);
        status.setTextSize(18);
        status.setText(Device.read(this).describe());
        root.addView(status);

        add("١. تشغيل خدمة إمكانية الوصول", new View.OnClickListener() {
            @Override public void onClick(View v) {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            }
        });
        TextView micWhy = new TextView(this);
        micWhy.setTextSize(17);
        micWhy.setText("المايكروفون ضروري عشان تسمع أوامرك. التطبيق ما يسجل إلا لما تضغط زر الهيدست أو الإشعار، وما يرسل الصوت خارج الهاتف.");
        root.addView(micWhy);

        add("٢. إذن المايكروفون", new View.OnClickListener() {
            @Override public void onClick(View v) {
                String why = "رح أطلب إذن المايكروفون. التطبيق ما يسجل إلا وقت ما تضغط. اضغط السماح.";
                if (VoiceService.I != null) VoiceService.I.announce(why);
                status.setText(why);
                requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
            }
        });
        add("٣. إذن الكاميرا للفلاش", new View.OnClickListener() {
            @Override public void onClick(View v) {
                requestPermissions(new String[]{Manifest.permission.CAMERA}, 2);
            }
        });
        add("٤. إذن الظهور فوق التطبيقات", new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(MainActivity.this)) {
                    startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:" + getPackageName())));
                } else {
                    status.setText("الإذن موجود");
                }
            }
        });
        add("٥. دليل التثبيت كامل", new View.OnClickListener() {
            @Override public void onClick(View v) { showGuide(); }
        });
        add("اختبار: اسمع أمراً واحداً", new View.OnClickListener() {
            @Override public void onClick(View v) {
                Intent i = new Intent(MainActivity.this, VoiceService.class).setAction(VoiceService.ACTION_LISTEN);
                try { startService(i); } catch (Throwable t) { status.setText("شغّل خدمة إمكانية الوصول أولاً"); }
            }
        });
        add("أرسل سجل التجارب", new View.OnClickListener() {
            @Override public void onClick(View v) { shareTrace(); }
        });
        TextView backendTitle = new TextView(this);
        backendTitle.setTextSize(18);
        backendTitle.setText("التمييز العربي:");
        root.addView(backendTitle);
        add("تلقائي (المستحسن)", new View.OnClickListener() {
            @Override public void onClick(View v) { setBackend("auto", "تلقائي"); }
        });
        add("على الجهاز فقط", new View.OnClickListener() {
            @Override public void onClick(View v) { setBackend("ondevice", "على الجهاز"); }
        });
        add("فوسك المحلي بدون إنترنت", new View.OnClickListener() {
            @Override public void onClick(View v) { setBackend("vosk", "فوسك المحلي"); }
        });
        add("على النت (يرسل الصوت لجوجل)", new View.OnClickListener() {
            @Override public void onClick(View v) {
                new Prefs(MainActivity.this).networkAllowed(true);
                setBackend("network", "على النت");
            }
        });

        final Button downloadButton = add("نزّل النموذج (٣١٨ ميغا)", new View.OnClickListener() {
            @Override public void onClick(View v) { startDownload(); }
        });

        add("تحقق من التحديث", new View.OnClickListener() {
            @Override public void onClick(View v) { checkForUpdate(); }
        });

        add("أرسل بلا تأكيد: مقفول", new View.OnClickListener() {
            @Override public void onClick(View v) {
                Prefs p = new Prefs(MainActivity.this);
                boolean next = !p.sendWithoutConfirm();
                p.sendWithoutConfirm(next);
                String msg = next ? "صار الإرسال بلا تأكيد" : "رجع التأكيد قبل الإرسال";
                status.setText(msg);
                if (VoiceService.I != null) VoiceService.I.announce(msg);
                ((Button) v).setText(next ? "أرسل بلا تأكيد: مفتوح" : "أرسل بلا تأكيد: مقفول");
            }
        });

        add("حالة الأذونات", new View.OnClickListener() {
            @Override public void onClick(View v) { status.setText(permissionReport()); }
        });
    }

    private Button add(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextSize(20);
        b.setOnClickListener(l);
        root.addView(b);
        return b;
    }

    private void checkForUpdate() {
        if (Updater.busy() || ModelDownload.running()) {
            String msg = "في تنزيل شغال، خلصه أول";
            status.setText(msg);
            if (VoiceService.I != null) VoiceService.I.announce(msg);
            return;
        }
        status.setText("أفحص التحديث...");
        if (VoiceService.I != null) VoiceService.I.announce("أفحص التحديث");
        Updater.check(this, new Updater.Progress() {
            private int last = -1;
            @Override public void say(final String text) {
                runOnUiThread(new Runnable() { @Override public void run() {
                    status.setText(text);
                    if (VoiceService.I != null) VoiceService.I.announce(text);
                }});
            }
            @Override public void percent(final int pct) {
                runOnUiThread(new Runnable() { @Override public void run() {
                    status.setText("التنزيل " + pct + " بالمية");
                    if (pct / 10 != last) {
                        last = pct / 10;
                        if (VoiceService.I != null) VoiceService.I.announce("التنزيل " + pct + " بالمية");
                    }
                }});
            }
            @Override public void done(final boolean ok, final String message) {
                runOnUiThread(new Runnable() { @Override public void run() {
                    status.setText(message);
                    if (VoiceService.I != null) VoiceService.I.announce(message);
                }});
            }
        });
    }

    private void startDownload() {
        if (!Net.allowed(this)) {
            String msg = "هذه النسخة بلا إنترنت. نزّل النسخة الكاملة من صفحة الإصدارات مرة واحدة.";
            status.setText(msg);
            if (VoiceService.I != null) VoiceService.I.announce(msg);
            return;
        }
        if (ModelPack.ready(this)) {
            String msg = "النموذج موجود وجاهز، ما يحتاج تنزيل";
            status.setText(msg);
            if (VoiceService.I != null) VoiceService.I.announce(msg);
            return;
        }
        ModelDownload.start(this, new ModelDownload.Progress() {
            private int lastSaid = -1;
            @Override public void onProgress(final int percent, long bytes, long total) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        status.setText("التنزيل " + percent + " بالمية");
                        if (percent / 10 != lastSaid) {
                            lastSaid = percent / 10;
                            if (VoiceService.I != null) VoiceService.I.announce("التنزيل " + percent + " بالمية");
                        }
                    }
                });
            }
            @Override public void onDone(final boolean ok, final String message) {
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        status.setText(message);
                        if (VoiceService.I != null) VoiceService.I.announce(message);
                    }
                });
            }
        });
    }

    private String permissionReport() {
        StringBuilder sb = new StringBuilder();
        sb.append("مايكروفون: ").append(granted(Manifest.permission.RECORD_AUDIO) ? "نعم" : "لا").append(". ");
        sb.append("كاميرا: ").append(granted(Manifest.permission.CAMERA) ? "نعم" : "لا").append(". ");
        boolean overlay = Build.VERSION.SDK_INT < 23 || Settings.canDrawOverlays(this);
        sb.append("الظهور فوق التطبيقات: ").append(overlay ? "نعم" : "لا").append(". ");
        sb.append("خدمة إمكانية الوصول: ").append(VoiceService.I != null ? "شغالة" : "موقفة").append(". ");
        return sb.toString();
    }

    private void setBackend(String value, String label) {
        Prefs p = new Prefs(this);
        p.backend(value);
        if (value.equals("ondevice")) p.onDeviceBroken(false);
        String msg = "التمييز صار: " + label;
        status.setText(msg);
        if (VoiceService.I != null) VoiceService.I.announce(msg);
    }

    private boolean granted(String p) {
        return checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED;
    }

    private void showGuide() {
        try {
            status.setText(VoiceService.readAsset(this, "guide_ar.txt"));
        } catch (Throwable t) {
            status.setText("ما قدرت أقرأ الدليل");
        }
    }

    private void shareTrace() {
        try {
            File f = new File(getFilesDir(), "trace.log");
            if (!f.exists()) { status.setText("ما في سجل بعد"); return; }
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_STREAM, TraceProvider.URI);
            i.putExtra(Intent.EXTRA_SUBJECT, "سجل مساعدي");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Intent chooser = Intent.createChooser(i, "أرسل السجل");
            chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(chooser);
            status.setText("جهزت السجل، اختر تطبيقاً لإرساله");
        } catch (Throwable t) {
            status.setText("ما قدرت أشارك السجل");
        }
    }
}
