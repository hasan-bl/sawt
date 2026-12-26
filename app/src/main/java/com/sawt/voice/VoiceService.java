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
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * The voice loop, as a session: it listens, acts, speaks the result and arms itself again,
 * until he says stop or the silence timeout ends it.
 */
public class VoiceService extends AccessibilityService {

    public static final String ACTION_LISTEN = "com.sawt.voice.LISTEN";
    private static final int NOTIF_ID = 7;
    private static final String CHANNEL = "sawt";

    private static final long SILENCE_NUDGE_MS = 15000;
    private static final long SILENCE_STOP_MS = 45000;
    private static final long CONFIRM_WINDOW_MS = 30000;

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
    private ToneGenerator tone;

    private final Handler main = new Handler(Looper.getMainLooper());

    // session state
    private boolean sessionActive;
    private long lastHeardAt;
    private long speakUntil;
    private int silenceStage;
    private boolean arming;
    private boolean listening;

    // confirmation state
    private Match pending;
    private long pendingAt;
    private int confirmAsks;

    private String lastSpoken = "";

    // reading session state
    private List<String> chatNames = new ArrayList<>();
    private int chatIndex = -1;
    private List<String> messages = new ArrayList<>();
    private int messageIndex = -1;
    private String readingChat = "";

    private void bootstrap() {
        if (prefs == null) prefs = new Prefs(this);
        ensureReady();
        if (apps == null) apps = new Apps(this);
        if (ui == null) ui = new Ui(this);
        if (actions == null) actions = new Actions(this);
        if (device == null) device = Device.read(this);
    }

    /** Loads the command table, logging the real reason when it fails instead of failing silently. */
    private boolean ensureReady() {
        if (table != null) return true;
        try {
            table = new CommandTable(readAsset(this, "commands.json"));
            Trace.log(this, "table loaded, commands ready");
            return true;
        } catch (Throwable t) {
            Trace.log(this, "table load FAILED: " + Trace.describe(t));
            return false;
        }
    }

    private final java.util.Map<String, Long> lastSaid = new java.util.HashMap<>();

    /** Says a recurring failure at most once a minute, so it cannot flood his ears. */
    private void announceOnce(String key, String text) {
        Long last = lastSaid.get(key);
        long now = System.currentTimeMillis();
        if (last != null && now - last < 60000) {
            Trace.log(this, "suppressed repeat: " + text);
            return;
        }
        lastSaid.put(key, now);
        announce(text);
    }

    @Override public void onServiceConnected() {
        super.onServiceConnected();
        I = this;
        bootstrap();
        postOngoing("قل «اسمع» من الإشعار أو اضغط زر الهيدست");
        if (recordGranted()) ensureForeground();
        else Trace.log(this, "mic permission not granted yet; foreground service not started");
        setupMediaSession();
        Asr.logLanguageSupport(this);
        showBubble();
        announce("جاهز. اضغط زر الهيدست أو الإشعار لتحكي.");
        Trace.log(this, "service connected; " + device.describe() + "; internet=" + Net.allowed(this)
                + "; modelReady=" + ModelPack.ready(this));
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { }

    @Override public void onInterrupt() { }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        bootstrap();
        if (intent != null && ACTION_LISTEN.equals(intent.getAction())) listen();
        return START_STICKY;
    }

    @Override public void onDestroy() {
        sessionActive = false;
        main.removeCallbacksAndMessages(null);
        if (asr != null) asr.stop();
        if (session != null) session.release();
        if (tone != null) { tone.release(); tone = null; }
        super.onDestroy();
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

    private void showBubble() {
        try {
            if (Build.VERSION.SDK_INT >= 23 && !Settings.canDrawOverlays(this)) return;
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

    // ------------------------------------------------------------------ permissions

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

    private void openAppSettings() {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName()));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Throwable t) {
            Trace.log(this, "cannot open app settings: " + t);
        }
    }

    // ------------------------------------------------------------------ session

    void listen() {
        if (!ensureReady()) {
            Trace.log(this, "listen refused: command table unavailable");
            announceOnce("table", "جدول الأوامر ما تحمّل. السبب مسجل في السجل، أرسله لي.");
            return;
        }
        if (!recordGranted()) {
            Trace.log(this, "mic permission not granted; asking");
            announce("لازم تسمح للمايكروفون أول. رح أفتح شاشة أذونات التطبيق. اضغط الأذونات، ثم المايكروفون، ثم السماح، وبعدها ارجع.");
            openAppSettings();
            return;
        }
        ensureForeground();
        if (sessionActive) { arm(); return; }
        sessionActive = true;
        silenceStage = 0;
        lastHeardAt = System.currentTimeMillis();
        Trace.log(this, "session start");
        arm();
        main.removeCallbacks(ticker);
        main.postDelayed(ticker, 3000);
    }

    private void endSession(String message) {
        sessionActive = false;
        arming = false;
        listening = false;
        main.removeCallbacks(ticker);
        if (asr != null) asr.stop();
        pending = null;
        postOngoing("قل «اسمع» من الإشعار أو اضغط زر الهيدست");
        Trace.log(this, "session end: " + message);
        announce(message);
    }

    private void beep() {
        try {
            if (tone == null) tone = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 45);
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 90);
        } catch (Throwable ignored) { }
    }

    /** Arms the recogniser again once the announcement has finished playing. */
    private void arm() {
        if (!sessionActive || arming) return;
        arming = true;
        long wait = speakUntil - System.currentTimeMillis();
        if (wait > 0) {
            main.postDelayed(new Runnable() { @Override public void run() { arming = false; arm(); } }, wait + 250);
            return;
        }
        if (listening) { arming = false; return; }
        arming = false;
        listening = true;
        beep();
        postOngoing("أسمعك...");
        startAsr(pickBackend());
    }

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            if (!sessionActive) return;
            long idle = System.currentTimeMillis() - lastHeardAt;
            if (idle > SILENCE_STOP_MS) {
                endSession("وقفت الاستماع، اضغط لما تحتاجني");
                return;
            }
            if (idle > SILENCE_NUDGE_MS && silenceStage < 1) {
                silenceStage = 1;
                announce("بستنى");
            }
            main.postDelayed(this, 3000);
        }
    };

    private String pickBackend() {
        String b = prefs.backend();
        if (!"auto".equals(b)) return b;
        if (!prefs.onDeviceBroken() && device.onDeviceAsr && device.sdk >= 33) return "ondevice";
        return "vosk";
    }

    private void startAsr(final String backend) {
        Trace.log(this, "asr start backend=" + backend + " language=ar");
        asr = Asr.create(this, backend, prefs);
        asr.start(new Asr.Sink() {
            @Override public void onText(String text) {
                listening = false;
                postOngoing("أسمعك...");
                Trace.log(VoiceService.this, "asr result backend=" + backend + " text=" + text);
                lastHeardAt = System.currentTimeMillis();
                silenceStage = 0;
                heard(text);
            }
            @Override public void onError(String message) {
                listening = false;
                Trace.log(VoiceService.this, "asr error backend=" + backend + ": " + message);
                if (pending != null) {
                    pending = null;
                    announce("ما سمعت جواب، ألغيت");
                } else if (message != null && message.startsWith("ما سمعت شي")) {
                    // silence is the normal state of a session; the ticker handles it
                    if (sessionActive) main.postDelayed(new Runnable() {
                        @Override public void run() { if (sessionActive) arm(); }
                    }, 300);
                } else {
                    announce(message);
                    if (sessionActive) main.postDelayed(new Runnable() {
                        @Override public void run() { if (sessionActive) arm(); }
                    }, 800);
                }
            }
            @Override public void onLanguageUnavailable(String message) {
                listening = false;
                Trace.log(VoiceService.this, "language unavailable backend=" + backend);
                if ("ondevice".equals(backend)) {
                    prefs.onDeviceBroken(true);
                    announce("التمييز العربي على الجهاز غير منصّب. رح أستخدم فوسك المحلي، بدون إنترنت.");
                    main.postDelayed(new Runnable() {
                        @Override public void run() { if (sessionActive) startAsr("vosk"); }
                    }, 1500);
                } else {
                    announce(message);
                }
            }
        });
    }

    // ------------------------------------------------------------------ understanding

    private void heard(String text) {
        if (pending != null) {
            handleConfirm(text);
            return;
        }
        List<Match> plan = table.parse(text);
        if (plan.isEmpty()) {
            announce("ما فهمت. قل مساعدة لتسمع الأوامر.");
            return;
        }
        StringBuilder heardBack = new StringBuilder();
        for (Match m : plan) {
            if (m.id.equals("yes") || m.id.equals("no")) continue;
            if (heardBack.length() > 0) heardBack.append("، ثم ");
            heardBack.append(describe(m));
        }
        if (heardBack.length() > 0) Trace.log(this, "plan: " + heardBack);

        for (Match m : plan) {
            long t0 = System.currentTimeMillis();
            Step r = exec(m);
            long ms = System.currentTimeMillis() - t0;
            Trace.log(this, "step " + m.id + (m.target.isEmpty() ? "" : " [" + m.target + "]") + " ok=" + r.ok + " ms=" + ms + " :: " + r.message);
            if (r.message != null && !r.message.isEmpty()) announce(r.message);
            if (!r.continuePlan) return;
        }
    }

    private String describe(Match m) {
        switch (m.id) {
            case "open_app": return "أفتح " + m.target;
            case "search": case "open_chat": return "أبحث عن " + m.target;
            case "send_message": return "أرسل رسالة";
            case "read_unread": return "أقرأ غير المقروء";
            case "read_all_messages": return "أقرأ الرسائل";
            case "next": return "التالي";
            case "click": return "أدوس " + m.target;
            default: return m.id;
        }
    }

    private void handleConfirm(String text) {
        if (System.currentTimeMillis() - pendingAt > CONFIRM_WINDOW_MS) {
            pending = null;
            announce("انتهى الوقت، ألغيت");
            return;
        }
        Match m = table.matchWhole(text);
        String n = Arabic.normalize(text);
        boolean yes = (m != null && m.id.equals("yes")) || n.contains("نعم") || n.contains("ارسل") || n.contains("ابعت") || n.contains("اكيد") || n.contains("ايوه");
        boolean no = (m != null && m.id.equals("no")) || n.contains("لا ترسل") || n.contains("الغ") || n.equals("لا") || n.startsWith("لا ") || n.contains("بلاش") || n.contains("تراجع");
        if (yes && !no) {
            Match p = pending;
            pending = null;
            Step r = doSend(p.text);
            Trace.log(this, "confirm send ok=" + r.ok + " :: " + r.message);
            announce(r.message);
            return;
        }
        if (no) {
            pending = null;
            announce("ألغيت، ما أرسلت شي");
            return;
        }
        if (confirmAsks++ >= 1) {
            pending = null;
            announce("ما فهمت جوابك، ألغيت الإرسال");
            return;
        }
        announce("نعم ولا؟");
        return;
    }

    // ------------------------------------------------------------------ execution

    static final class Step {
        final boolean ok;
        final boolean continuePlan;
        final String message;
        Step(boolean ok, boolean cont, String message) { this.ok = ok; this.continuePlan = cont; this.message = message; }
    }

    private Step ok(String message) { return new Step(true, true, message); }
    private Step stop(String message) { return new Step(false, false, message); }
    private Step soft(String message) { return new Step(false, true, message); }

    private Step exec(Match m) {
        String id = m.id;

        if (id.equals("open_app")) {
            if (m.target.isEmpty()) return stop("أي تطبيق؟");
            String resolved = apps.resolve(m.target);
            if (resolved == null) return stop("ما لقيت تطبيق اسمه " + m.target);
            if (resolved.startsWith("android.settings.")) {
                actions.openApp(resolved);
                return ok("فتحت الإعدادات");
            }
            String label = apps.labelOf(resolved);
            if (resolved.equals(ui.currentPackage())) return ok(label + " مفتوح قدامك");
            if (!actions.openApp(resolved)) return stop("ما قدرت أفتح " + label);
            boolean arrived = ui.waitForPackage(resolved, 8000);
            if (arrived) return ok("فتحت " + label);
            if (resolved.equals(ui.currentPackage())) return ok(label + " مفتوح قدامك");
            ui.dumpTree("open_app " + resolved);
            return soft("أرسلت الأمر لفتح " + label + " بس الشاشة ما تغيّرت");
        }

        if (id.equals("enable_screen_reader")) {
            actions.openApp("android.settings.ACCESSIBILITY_SETTINGS");
            return stop("أندرويد ما بيسمح لتطبيق يشغّل قارئ الشاشة. فتحت إعدادات إمكانية الوصول، شغّله بيدك.");
        }

        if (id.equals("search") || id.equals("open_chat")) {
            if (m.target.isEmpty()) return stop("أبحث عن شو؟");
            return stepSearch(m.target);
        }

        if (id.equals("send_message")) {
            if (m.text.isEmpty()) return stop("شو الرسالة؟");
            if (!prefs.sendWithoutConfirm()) {
                pending = m;
                pendingAt = System.currentTimeMillis();
                confirmAsks = 0;
                String who = readingChat.isEmpty() ? "الدردشة المفتوحة" : readingChat;
                return stop("أرسل لـ" + who + ": " + m.text + "؟ قل نعم، أو لا للإلغاء.");
            }
            return doSend(m.text);
        }

        if (id.equals("read_unread")) {
            chatNames = ui.unreadChats();
            chatIndex = -1;
            messages = new ArrayList<>();
            messageIndex = -1;
            if (chatNames.isEmpty()) return stop("ما في دردشات غير مقروءة");
            StringBuilder sb = new StringBuilder("عندك " + chatNames.size() + " غير مقروء. ");
            for (int i = 0; i < chatNames.size(); i++) sb.append(i + 1).append("، ").append(chatNames.get(i)).append(". ");
            sb.append("قل التالي، أو افتح واقرأ.");
            return ok(sb.toString());
        }

        if (id.equals("read_all_messages")) {
            if (chatNames.isEmpty()) { chatNames = ui.unreadChats(); chatIndex = 0; }
            if (chatIndex < 0 || chatIndex >= chatNames.size()) return stop("ما في دردشة مفتوحة");
            readingChat = chatNames.get(chatIndex);
            if (!ui.openChat(readingChat)) return stop("ما قدرت أفتح دردشة " + readingChat);
            messages = ui.messages();
            messageIndex = 0;
            if (messages.isEmpty()) return stop("ما في رسائل ظاهرة في " + readingChat);
            return ok("دردشة " + readingChat + ". " + messages.get(0));
        }

        if (id.equals("what_name")) {
            String name = readingChat.isEmpty() ? ui.title() : readingChat;
            return ok(name.isEmpty() ? "ما عرفت الاسم" : "الاسم " + name);
        }

        if (id.equals("next")) {
            if (!messages.isEmpty() && messageIndex + 1 < messages.size()) {
                messageIndex++;
                return ok(messages.get(messageIndex));
            }
            if (chatIndex + 1 < chatNames.size()) {
                chatIndex++;
                readingChat = chatNames.get(chatIndex);
                if (ui.openChat(readingChat)) {
                    messages = ui.messages();
                    messageIndex = messages.isEmpty() ? -1 : 0;
                    if (messageIndex >= 0) return ok("الدردشة " + (chatIndex + 1) + "، " + readingChat + ". " + messages.get(0));
                }
                return soft("الدردشة " + (chatIndex + 1) + "، " + readingChat);
            }
            return stop("خلصت الرسائل");
        }

        if (id.equals("repeat")) return ok(lastSpoken.isEmpty() ? "ما في شي لأعيده" : lastSpoken);

        if (id.equals("stop")) {
            sessionActive = false;
            main.removeCallbacks(ticker);
            if (asr != null) asr.stop();
            pending = null;
            messages = new ArrayList<>();
            chatNames = new ArrayList<>();
            chatIndex = -1;
            messageIndex = -1;
            postOngoing("قل «اسمع» من الإشعار أو اضغط زر الهيدست");
            return stop("وقفت");
        }

        if (id.equals("read_screen")) return ok(ui.readScreen());

        if (id.equals("click")) {
            AccessibilityNodeInfo n = ui.findByLabel(m.target);
            if (n == null) return stop("ما لقيت زر اسمه " + m.target);
            return ui.click(n) ? ok("دست " + m.target) : stop("ما قدرت أدوس " + m.target);
        }

        if (id.equals("volume_up")) return ok(actions.volumeUp());
        if (id.equals("volume_down")) return ok(actions.volumeDown());
        if (id.equals("mute")) return ok(actions.mute());
        if (id.equals("torch_on")) return ok(actions.torch(true));
        if (id.equals("torch_off")) return ok(actions.torch(false));
        if (id.equals("back")) { performGlobalAction(GLOBAL_ACTION_BACK); return ok("رجعت"); }
        if (id.equals("home")) { performGlobalAction(GLOBAL_ACTION_HOME); return ok("الرئيسية"); }
        if (id.equals("notifications")) { performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS); return ok("الإشعارات"); }

        if (id.equals("download_model")) {
            if (!Net.allowed(this)) return stop("هذه النسخة بلا إنترنت. نزّل النسخة الكاملة من صفحة الإصدارات مرة واحدة.");
            if (ModelPack.ready(this)) return ok("النموذج موجود وجاهز");
            if (ModelDownload.running()) return ok("التنزيل شغال، بستنى");
            ModelDownload.start(this, new ModelDownload.Progress() {
                private int lastSaid = -1;
                @Override public void onProgress(int percent, long bytes, long total) {
                    int ten = percent / 10;
                    if (ten != lastSaid) {
                        lastSaid = ten;
                        announce("التنزيل " + percent + " بالمية");
                    }
                }
                @Override public void onDone(boolean ok, String message) { announce(message); }
            });
            return ok("بلشت أنزّل النموذج، ٣١٨ ميغابايت. بقول لك النسبة كل عشر بالمية. تقدر تسكتني وتكمل.");
        }

        if (id.equals("check_update")) {
            if (!Net.allowed(this)) return stop("هذه النسخة بلا إنترنت. افتح صفحة الإصدارات من المتصفح.");
            if (Updater.busy() || ModelDownload.running()) return stop("في تنزيل شغال، خلصه أول");
            Updater.check(this, new Updater.Progress() {
                private int last = -1;
                @Override public void say(String text) { announce(text); }
                @Override public void percent(int percent) {
                    if (percent / 10 != last) { last = percent / 10; announce("التنزيل " + percent + " بالمية"); }
                }
                @Override public void done(boolean ok, String message) { announce(message); }
            });
            return ok("أفحص التحديث");
        }

        if (id.equals("help")) {
            return ok("الأوامر: افتح تطبيق. ابحث عن اسم. دوس على اسم زر. اقرا الشاشة. اقرا الدردشات الغير مقروءة. "
                    + "اقرا كل الرسائل. التالي. أعد. أرسل. توقف. علي الصوت، نزل الصوت، اكتم. شغل الفلاش، طفي الفلاش. "
                    + "رجوع، الرئيسية، الإشعارات.");
        }

        if (id.equals("debug_tree")) {
            StringBuilder sb = new StringBuilder();
            for (AccessibilityNodeInfo n : ui.all()) {
                String s = Ui.text(n);
                if (!s.isEmpty()) sb.append(s).append(" | ");
                if (sb.length() > 4000) break;
            }
            Trace.log(this, "tree: " + sb);
            return ok("سجلت الشجرة في السجل، " + ui.all().size() + " عنصر");
        }

        return soft("ما فهمت");
    }

    /** Search inside the open app, then open the result, checking the screen at each step. */
    private Step stepSearch(String what) {
        long t0 = System.currentTimeMillis();
        if (!ui.pressSearch()) {
            Trace.log(this, "search: no search control");
            ui.dumpTree("search: no control");
            return stop("ما لقيت زر البحث. قل: اسرد الشجرة، وأرسل السجل، حتى أضبط الأسماء على تطبيقك.");
        }
        if (!ui.waitForInput(3000)) {
            Trace.log(this, "search: no field after " + (System.currentTimeMillis() - t0) + "ms");
            ui.dumpTree("search: no field");
            return stop("ضغطت البحث بس ما ظهر مربع أكتب فيه");
        }
        AccessibilityNodeInfo field = ui.findEditText();
        if (field == null || !ui.setText(field, what)) {
            Trace.log(this, "search: cannot type");
            return stop("ما قدرت أكتب في البحث");
        }
        if (!ui.waitForText(what, 5000)) {
            Trace.log(this, "search: no result named " + what);
            ui.dumpTree("search: no result");
            return stop("ما لقيت جهة اتصال باسم " + what + ". قل الاسم مرة ثانية.");
        }
        AccessibilityNodeInfo hit = ui.findByLabel(what);
        if (hit == null || !ui.click(hit)) {
            Trace.log(this, "search: cannot open result");
            return stop("لقيت " + what + " بس ما قدرت أفتحها");
        }
        boolean chatOpen = ui.waitForInput(5000);
        String title = ui.title();
        String want = Arabic.normalize(what);
        String got = Arabic.normalize(title);
        boolean confirmed = !got.isEmpty() && (got.contains(want) || want.contains(got) || Arabic.similar(got, want));
        Trace.log(this, "search done in " + (System.currentTimeMillis() - t0) + "ms chatOpen=" + chatOpen
                + " title=" + title + " confirmed=" + confirmed);
        if (!confirmed) {
            ui.dumpTree("search: title mismatch");
            return stop("لقيت " + what + " بس الاسم اللي انفتح مش مؤكد. ما رح أكمل. قل الاسم مرة ثانية.");
        }
        readingChat = title.isEmpty() ? what : title;
        return chatOpen ? ok("فتحت " + readingChat) : soft("فتحت " + readingChat + " بس ما ظهر مربع الرسالة");
    }

    private Step doSend(String text) {
        long t0 = System.currentTimeMillis();
        AccessibilityNodeInfo field = ui.findEditText();
        if (field == null) {
            ui.dumpTree("send: no input field");
            return stop("ما لقيت مربع الكتابة، افتح المحادثة أول");
        }
        if (!ui.setText(field, text)) return stop("ما قدرت أكتب الرسالة");
        if (!ui.waitForText(text, 3000)) return stop("كتبت الرسالة بس ما ظهرت في المربع");
        if (!ui.pressSend()) return stop("ما لقيت زر الإرسال");
        boolean cleared = ui.waitForInputEmpty(5000);
        Trace.log(this, "send done in " + (System.currentTimeMillis() - t0) + "ms cleared=" + cleared);
        if (!cleared) return soft("ضغطت الإرسال بس المربع ما فرغ. تأكد إنها انبعتت");
        return ok("أرسلت");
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
        long estimate = Math.min(9000, 700 + (long) text.length() * 55);
        speakUntil = System.currentTimeMillis() + estimate;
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
        if (listening && asr != null) {
            try { asr.stop(); } catch (Throwable ignored) { }
            listening = false;
        }
        if (sessionActive) {
            main.removeCallbacksAndMessages(null);
            main.postDelayed(new Runnable() { @Override public void run() { if (sessionActive) arm(); } }, estimate + 300);
            main.postDelayed(ticker, 3000);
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
