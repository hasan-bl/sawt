package com.sawt.voice;

import android.accessibilityservice.AccessibilityService;
import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.provider.Settings;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/** The whole voice loop: trigger, recognise, map to an intent, act, speak. */
public class VoiceService extends AccessibilityService {

    public static final String ACTION_LISTEN = "com.sawt.voice.LISTEN";
    private static final int NOTIF_ID = 7;
    private static final String CHANNEL = "sawt";

    static VoiceService I;

    private Prefs prefs;
    private CommandTable table;
    private Apps apps;
    private Ui ui;
    private Actions actions;
    private Asr asr;
    private Device device;
    private MediaSession session;
    private android.view.View bubble;

    private Match pending;
    private long pendingAt;
    private String lastSpoken = "";

    private List<String> chatNames = new ArrayList<>();
    private int chatIndex = -1;
    private List<String> messages = new ArrayList<>();
    private int messageIndex = -1;
    private String readingChat = "";

    @Override public void onServiceConnected() {
        super.onServiceConnected();
        I = this;
        prefs = new Prefs(this);
        try { table = new CommandTable(readAsset(this, "commands.json")); } catch (Throwable t) { table = null; }
        apps = new Apps(this);
        ui = new Ui(this);
        actions = new Actions(this);
        device = Device.read(this);
        postOngoing("قل «اسمع» من الإشعار أو اضغط زر الهيدست");
        if (recordGranted()) {
            ensureForeground();
        } else {
            Trace.log(this, "mic permission not granted yet; foreground service not started");
        }
        setupMediaSession();
        Asr.logLanguageSupport(this);
        showBubble();
        announce("جاهز. اضغط زر الهيدست أو الإشعار لتحكي.");
        Trace.log(this, "service connected; " + device.describe());
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }

    @Override public void onInterrupt() { }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_LISTEN.equals(intent.getAction())) listen();
        return START_STICKY;
    }

    /** The floating bubble: a licence for the overlay permission and a fallback trigger. */
    private void showBubble() {
        try {
            if (Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.canDrawOverlays(this)) return;
            if (bubble != null) return;
            final android.widget.TextView v = new android.widget.TextView(this);
            v.setText("🎤");
            v.setTextSize(26);
            v.setGravity(android.view.Gravity.CENTER);
            v.setBackgroundColor(0xCC1565C0);
            v.setContentDescription("اسمع");
            v.setOnClickListener(new android.view.View.OnClickListener() {
                @Override public void onClick(android.view.View view) { listen(); }
            });
            v.setOnLongClickListener(new android.view.View.OnLongClickListener() {
                @Override public boolean onLongClick(android.view.View view) {
                    Intent i = new Intent(VoiceService.this, MainActivity.class);
                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(i);
                    return true;
                }
            });
            android.view.WindowManager wm = (android.view.WindowManager) getSystemService(WINDOW_SERVICE);
            android.view.WindowManager.LayoutParams lp = new android.view.WindowManager.LayoutParams(
                    140, 140,
                    Build.VERSION.SDK_INT >= 26 ? android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                            : android.view.WindowManager.LayoutParams.TYPE_PHONE,
                    android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    android.graphics.PixelFormat.TRANSLUCENT);
            lp.gravity = android.view.Gravity.TOP | android.view.Gravity.START;
            lp.x = 20;
            lp.y = 320;
            wm.addView(v, lp);
            bubble = v;
        } catch (Throwable t) {
            Trace.log(this, "bubble failed: " + t);
        }
    }

    // ------------------------------------------------------------------ triggers

    private void setupMediaSession() {
        try {
            session = new MediaSession(this, "sawt");
            session.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS);
            session.setPlaybackState(new PlaybackState.Builder().setState(PlaybackState.STATE_PAUSED, 0, 1f).build());
            session.setCallback(new MediaSession.Callback() {
                @Override public boolean onMediaButtonEvent(Intent mediaButtonIntent) {
                    KeyEvent e = mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                    if (e != null && e.getAction() == KeyEvent.ACTION_DOWN) {
                        int code = e.getKeyCode();
                        if (code == KeyEvent.KEYCODE_HEADSETHOOK || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                                || code == KeyEvent.KEYCODE_MEDIA_PLAY || code == KeyEvent.KEYCODE_MEDIA_NEXT) {
                            listen();
                            return true;
                        }
                    }
                    return super.onMediaButtonEvent(mediaButtonIntent);
                }
            });
            session.setActive(true);
        } catch (Throwable t) {
            Trace.log(this, "media session failed: " + t);
        }
    }

    private Notification notification(String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW);
            nm.createNotificationChannel(ch);
        }
        Intent listen = new Intent(this, VoiceService.class).setAction(ACTION_LISTEN);
        PendingIntent pi = PendingIntent.getService(this, 1, listen,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        PendingIntent open = PendingIntent.getActivity(this, 2, new Intent(this, MainActivity.class),
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = (Build.VERSION.SDK_INT >= 26) ? new Notification.Builder(this, CHANNEL) : new Notification.Builder(this);
        return b.setContentTitle(getString(R.string.app_name))
                .setContentText(text)
                .setSmallIcon(R.drawable.ic)
                .setOngoing(true)
                .setContentIntent(open)
                .addAction(new Notification.Action.Builder(null, "اسمع", pi).build())
                .build();
    }

    // ------------------------------------------------------------------ listening

    boolean recordGranted() {
        if (Build.VERSION.SDK_INT < 23) return true;
        try {
            return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private void postOngoing(String text) {
        try {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            nm.notify(NOTIF_ID, notification(text));
        } catch (Throwable t) {
            Trace.log(this, "notification failed: " + t);
        }
    }

    /** Foreground with the microphone type is only legal once RECORD_AUDIO is actually granted. */
    private void ensureForeground() {
        if (!recordGranted()) return;
        try {
            startForeground(NOTIF_ID, notification("قل «اسمع» من الإشعار أو اضغط زر الهيدست"));
        } catch (Throwable t) {
            Trace.log(this, "foreground refused: " + t);
        }
    }

    private String pickBackend() {
        String b = prefs.backend();
        if (!"auto".equals(b)) return b;
        if (!prefs.onDeviceBroken() && device.onDeviceAsr && device.sdk >= 33) return "ondevice";
        return "vosk";
    }

    void listen() {
        if (table == null) { announce("جدول الأوامر ما تحمّل"); return; }
        if (!recordGranted()) {
            Trace.log(this, "mic permission not granted; asking");
            announce("لازم تسمح للمايكروفون أول. رح أفتح شاشة أذونات التطبيق. اضغط الأذونات، ثم المايكروفون، ثم السماح، وبعدها ارجع.");
            openAppSettings();
            return;
        }
        ensureForeground();
        postOngoing("أسمعك...");
        startAsr(pickBackend());
    }

    private void startAsr(final String backend) {
        Trace.log(this, "asr start backend=" + backend + " language=ar");
        asr = Asr.create(this, backend, prefs);
        asr.start(new Asr.Sink() {
            @Override public void onText(String text) {
                postOngoing("قل «اسمع» من الإشعار");
                Trace.log(VoiceService.this, "asr result backend=" + backend + " text=" + text);
                heard(text);
            }
            @Override public void onError(String message) {
                postOngoing("قل «اسمع» من الإشعار");
                Trace.log(VoiceService.this, "asr error backend=" + backend + ": " + message);
                if (pending != null) { pending = null; announce("ما سمعت جواب، ألغيت"); }
                else announce(message);
            }
            @Override public void onLanguageUnavailable(String message) {
                Trace.log(VoiceService.this, "language unavailable backend=" + backend);
                if ("ondevice".equals(backend)) {
                    prefs.onDeviceBroken(true);
                    announce("التمييز العربي على الجهاز غير منصّب. رح أستخدم فوسك المحلي، بدون إنترنت.");
                    startAsr("vosk");
                } else {
                    announce(message);
                }
            }
        });
    }

    private void openAppSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            Trace.log(this, "cannot open app settings: " + t);
        }
    }

    private void heard(String text) {
        Trace.log(this, "heard: " + text);
        if (pending != null) {
            handleConfirm(text);
            return;
        }
        List<Match> plan = table.parse(text);
        if (plan.isEmpty()) { announce("ما فهمت. قل مساعدة لتسمع الأوامر."); return; }
        for (Match m : plan) {
            Trace.log(this, "intent: " + m);
            if (!exec(m)) break;
        }
    }

    private void handleConfirm(String text) {
        if (System.currentTimeMillis() - pendingAt > 30000) { pending = null; announce("انتهى الوقت، ألغيت"); return; }
        Match m = table.matchWhole(text);
        if (m == null) { announce("نعم ولا؟"); return; }
        if (m.id.equals("yes")) {
            Match p = pending;
            pending = null;
            doSend(p.target, p.text);
        } else if (m.id.equals("no")) {
            pending = null;
            announce("ألغيت، ما أرسلت شي");
        } else {
            announce("نعم ولا؟");
        }
    }

    // ------------------------------------------------------------------ execution

    private boolean exec(Match m) {
        String id = m.id;
        if (id.equals("open_app")) {
            String t = m.target.isEmpty() ? "" : m.target;
            if (t.isEmpty()) { announce("أي تطبيق؟"); return false; }
            String resolved = apps.resolve(t);
            if (resolved == null) { announce("ما لقيت تطبيق اسمه " + t); return false; }
            if (actions.openApp(resolved)) {
                announce("فتحت " + (resolved.startsWith("android.settings.") ? t : apps.labelOf(resolved)));
                return true;
            }
            announce("ما قدرت أفتح " + t);
            return false;
        }
        if (id.equals("enable_screen_reader")) {
            announce("أندرويد ما بيسمح لتطبيق يشغّل قارئ الشاشة. رح أفتح إعدادات إمكانية الوصول، شغّله بيدك.");
            actions.openApp("android.settings.ACCESSIBILITY_SETTINGS");
            return false;
        }
        if (id.equals("read_unread")) {
            chatNames = ui.unreadChats();
            chatIndex = -1;
            messages = new ArrayList<>();
            messageIndex = -1;
            if (chatNames.isEmpty()) { announce("ما في دردشات غير مقروءة"); return false; }
            StringBuilder sb = new StringBuilder("عندك " + chatNames.size() + " غير مقروء. ");
            for (int i = 0; i < chatNames.size(); i++) sb.append(i + 1).append("، ").append(chatNames.get(i)).append(". ");
            sb.append("قل التالي، أو افتح واقرأ.");
            announce(sb.toString());
            return true;
        }
        if (id.equals("read_all_messages")) {
            if (chatNames.isEmpty()) {
                chatNames = ui.unreadChats();
                chatIndex = 0;
            }
            if (chatIndex < 0 || chatIndex >= chatNames.size()) { announce("ما في دردشة مفتوحة"); return false; }
            readingChat = chatNames.get(chatIndex);
            if (!ui.openChat(readingChat)) { announce("ما قدرت أفتح دردشة " + readingChat); return false; }
            messages = ui.messages();
            messageIndex = 0;
            if (messages.isEmpty()) { announce("ما في رسائل ظاهرة في " + readingChat); return false; }
            announce("دردشة " + readingChat + ". " + messages.get(0));
            lastSpoken = messages.get(0);
            return true;
        }
        if (id.equals("what_name")) {
            String name = readingChat.isEmpty() ? ui.title() : readingChat;
            announce(name.isEmpty() ? "ما عرفت الاسم" : "الاسم " + name);
            return true;
        }
        if (id.equals("next")) {
            if (!messages.isEmpty() && messageIndex + 1 < messages.size()) {
                messageIndex++;
                announce(messages.get(messageIndex));
                lastSpoken = messages.get(messageIndex);
                return true;
            }
            if (chatIndex + 1 < chatNames.size()) {
                chatIndex++;
                readingChat = chatNames.get(chatIndex);
                announce("الدردشة " + (chatIndex + 1) + "، " + readingChat);
                if (ui.openChat(readingChat)) {
                    messages = ui.messages();
                    messageIndex = messages.isEmpty() ? -1 : 0;
                    if (messageIndex >= 0) { announce(messages.get(0)); lastSpoken = messages.get(0); }
                }
                return true;
            }
            announce("خلصت الرسائل");
            return false;
        }
        if (id.equals("repeat")) {
            announce(lastSpoken.isEmpty() ? "ما في شي لأعيده" : lastSpoken);
            return true;
        }
        if (id.equals("stop")) {
            if (asr != null) asr.stop();
            messages = new ArrayList<>();
            chatNames = new ArrayList<>();
            chatIndex = -1;
            messageIndex = -1;
            pending = null;
            announce("وقفت");
            return false;
        }
        if (id.equals("read_screen")) { announce(ui.readScreen()); return true; }
        if (id.equals("click")) {
            AccessibilityNodeInfo n = ui.findByLabel(m.target);
            if (n == null) { announce("ما لقيت زر اسمه " + m.target); return false; }
            boolean ok = ui.click(n);
            announce(ok ? "دست " + m.target : "ما قدرت أدوس " + m.target);
            return ok;
        }
        if (id.equals("search") || id.equals("open_chat")) {
            String what = m.target;
            if (what.isEmpty()) { announce("أبحث عن شو؟"); return false; }
            if (!ui.pressSearch()) { announce("ما لقيت زر البحث"); return false; }
            AccessibilityNodeInfo field = ui.findEditText();
            if (field == null || !ui.setText(field, what)) { announce("ما قدرت أكتب في البحث"); return false; }
            AccessibilityNodeInfo hit = ui.findByLabel(what);
            if (hit == null) { announce("ما لقيت " + what); return false; }
            boolean ok = ui.click(hit);
            readingChat = what;
            announce(ok ? "فتحت " + what : "ما قدرت أفتح " + what);
            return ok;
        }
        if (id.equals("send_message")) {
            if (m.text.isEmpty()) { announce("شو الرسالة؟"); return false; }
            if (prefs.confirmEverySend()) {
                pending = m;
                pendingAt = System.currentTimeMillis();
                announce("سأرسل إلى " + (readingChat.isEmpty() ? "الدردشة المفتوحة" : readingChat) + ": " + m.text
                        + ". قل نعم للإرسال أو لا للإلغاء.");
                return false;
            }
            doSend(m.target, m.text);
            return true;
        }
        if (id.equals("volume_up")) { announce(actions.volumeUp()); return true; }
        if (id.equals("volume_down")) { announce(actions.volumeDown()); return true; }
        if (id.equals("mute")) { announce(actions.mute()); return true; }
        if (id.equals("torch_on")) { announce(actions.torch(true)); return true; }
        if (id.equals("torch_off")) { announce(actions.torch(false)); return true; }
        if (id.equals("back")) { performGlobalAction(GLOBAL_ACTION_BACK); announce("رجعت"); return true; }
        if (id.equals("home")) { performGlobalAction(GLOBAL_ACTION_HOME); announce("الرئيسية"); return true; }
        if (id.equals("notifications")) { performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS); announce("الإشعارات"); return true; }
        if (id.equals("help")) {
            announce("الأوامر: افتح تطبيق. دوس على اسم زر. اقرا الشاشة. اقرا الدردشات الغير مقروءة. اقرا كل الرسائل. "
                    + "التالي. أعد. توقف. علي الصوت، نزل الصوت، اكتم. شغل الفلاش، طفي الفلاش. رجوع، الرئيسية، الإشعارات.");
            return true;
        }
        if (id.equals("debug_tree")) {
            StringBuilder sb = new StringBuilder();
            for (AccessibilityNodeInfo n : ui.all()) {
                String s = Ui.text(n);
                if (!s.isEmpty()) sb.append(s).append(" | ");
                if (sb.length() > 4000) break;
            }
            Trace.log(this, "tree: " + sb);
            announce("سجلت الشجرة في السجل، " + ui.all().size() + " عنصر");
            return true;
        }
        announce("ما فهمت");
        return false;
    }

    private void doSend(String target, String text) {
        AccessibilityNodeInfo field = ui.findEditText();
        if (field == null) { announce("ما لقيت مربع الكتابة"); return; }
        if (!ui.setText(field, text)) { announce("ما قدرت أكتب"); return; }
        if (!ui.pressSend()) { announce("ما لقيت زر الإرسال، الرسالة مكتوبة بس ما انبعتت"); return; }
        announce("أرسلت");
        Trace.log(this, "sent to " + target + ": " + text);
    }

    // ------------------------------------------------------------------ speaking

    static void sayFromAsr(String text) {
        VoiceService svc = I;
        if (svc != null) svc.announce(text);
    }

    void announce(String text) {
        if (text == null || text.trim().isEmpty()) return;
        lastSpoken = text;
        Trace.log(this, "say: " + text);
        try {
            AccessibilityEvent e = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_ANNOUNCEMENT);
            e.getText().add(text);
            e.setClassName(getClass().getName());
            e.setPackageName(getPackageName());
            android.view.accessibility.AccessibilityManager am =
                    (android.view.accessibility.AccessibilityManager) getSystemService(ACCESSIBILITY_SERVICE);
            am.sendAccessibilityEvent(e);
        } catch (Throwable t) {
            Trace.log(this, "announce failed: " + t);
        }
    }

    static String readAsset(Context c, String name) throws Exception {
        InputStream in = c.getAssets().open(name);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] b = new byte[8192];
        int n;
        while ((n = in.read(b)) > 0) out.write(b, 0, n);
        in.close();
        return out.toString("UTF-8");
    }
}
