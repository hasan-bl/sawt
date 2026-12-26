package com.sawt.voice;

import android.content.Context;
import android.content.Intent;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import org.vosk.Model;
import org.vosk.Recognizer;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** The recogniser layer. One interface, three interchangeable backends. */
public abstract class Asr {

    public interface Sink {
        void onText(String text);
        void onError(String arabicMessage);
        /** The chosen backend cannot handle Arabic here; the service should fall back. */
        default void onLanguageUnavailable(String arabicMessage) { onError(arabicMessage); }
    }

    static final int ERR_LANGUAGE_NOT_SUPPORTED = 12;
    static final int ERR_LANGUAGE_UNAVAILABLE = 13;

    public abstract String name();

    /** Records which Arabic paths this device actually offers. Fire and forget, for the log. */
    static void logLanguageSupport(final Context c) {
        if (android.os.Build.VERSION.SDK_INT < 33) {
            Trace.log(c, "lang check: android " + android.os.Build.VERSION.SDK_INT + ", no support query available");
            return;
        }
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override public void run() {
                SpeechRecognizer sr = null;
                try {
                    sr = SpeechRecognizer.createOnDeviceSpeechRecognizer(c);
                    Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                    i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                    final SpeechRecognizer f = sr;
                    sr.checkRecognitionSupport(i, c.getMainExecutor(), new android.speech.RecognitionSupportCallback() {
                        @Override public void onSupportResult(android.speech.RecognitionSupport s) {
                            Trace.log(c, "lang check installed=" + s.getInstalledOnDeviceLanguages()
                                    + " ondevice=" + s.getSupportedOnDeviceLanguages()
                                    + " online=" + s.getOnlineLanguages());
                            try { f.destroy(); } catch (Throwable ignored) { }
                        }
                        @Override public void onError(int e) {
                            Trace.log(c, "lang check error code=" + e);
                            try { f.destroy(); } catch (Throwable ignored) { }
                        }
                    });
                } catch (Throwable t) {
                    Trace.log(c, "lang check failed: " + t);
                    if (sr != null) { try { sr.destroy(); } catch (Throwable ignored) { } }
                }
            }
        });
    }
    public abstract void start(Sink sink);
    public abstract void stop();

    public static Asr create(Context c, String backend, Prefs p) {
        if ("ondevice".equals(backend)) return new AndroidAsr(c, false);
        if ("network".equals(backend)) return new AndroidAsr(c, true);
        if ("vosk".equals(backend)) return new VoskAsr(c);
        if ("whisper".equals(backend)) return new WhisperAsr(c, p);
        return new AndroidAsr(c, false);
    }

    // ---------------------------------------------------------------- Android on-device

    static final class AndroidAsr extends Asr {
        private final Context c;
        private final boolean network;
        private SpeechRecognizer sr;
        private Sink sink;
        private boolean busy;

        AndroidAsr(Context c, boolean network) { this.c = c.getApplicationContext(); this.network = network; }

        @Override public String name() { return network ? "network" : "ondevice"; }

        @Override public void start(final Sink s) {
            this.sink = s;
            new Handler(Looper.getMainLooper()).post(new Runnable() {
                @Override public void run() {
                    if (busy) return;
                    busy = true;
                    try {
                        if (sr == null) {
                            if (!network && android.os.Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(c)) {
                                sr = SpeechRecognizer.createOnDeviceSpeechRecognizer(c);
                            } else {
                                sr = SpeechRecognizer.createSpeechRecognizer(c);
                            }
                            sr.setRecognitionListener(new RecognitionListener() {
                                @Override public void onReadyForSpeech(Bundle b) { }
                                @Override public void onBeginningOfSpeech() { }
                                @Override public void onRmsChanged(float v) { }
                                @Override public void onBufferReceived(byte[] b) { }
                                @Override public void onEndOfSpeech() { }
                                @Override public void onError(int e) {
                                    busy = false;
                                    Trace.log(c, "asr error: code=" + e + " backend=" + name());
                                    if (e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                                        sink.onError("ما سمعت شي، جرب مرة ثانية");
                                    } else if (e == ERR_LANGUAGE_NOT_SUPPORTED || e == ERR_LANGUAGE_UNAVAILABLE) {
                                        sink.onLanguageUnavailable(network
                                                ? "التمييز العربي على النت غير متوفر على هذا الجهاز"
                                                : "التمييز العربي على الجهاز غير متوفر");
                                    } else if (e == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                                        sink.onError("إذن المايكروفون غير ممنوح");
                                    } else if (e == SpeechRecognizer.ERROR_NETWORK || e == SpeechRecognizer.ERROR_NETWORK_TIMEOUT) {
                                        sink.onError("النت ما عم يشتغل");
                                    } else {
                                        sink.onError("تعذّر التمييز، جرّب مرة ثانية");
                                    }
                                }
                                @Override public void onResults(Bundle b) {
                                    busy = false;
                                    ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                                    if (r != null && !r.isEmpty()) sink.onText(r.get(0));
                                    else sink.onError("ما سمعت شي");
                                }
                                @Override public void onPartialResults(Bundle b) { }
                                @Override public void onEvent(int t, Bundle b) { }
                            });
                        }
                        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar");
                        if (!network) i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
                        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
                        i.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, c.getPackageName());
                        sr.startListening(i);
                    } catch (Throwable t) {
                        busy = false;
                        sink.onError("تعذّر تشغيل التمييز: " + t.getClass().getSimpleName());
                    }
                }
            });
        }

        @Override public void stop() {
            new Handler(Looper.getMainLooper()).post(new Runnable() {
                @Override public void run() { if (sr != null) { try { sr.cancel(); } catch (Throwable ignored) { } } busy = false; }
            });
        }
    }

    // ---------------------------------------------------------------- Vosk, full vocabulary

    static final class VoskAsr extends Asr {
        private static Model model;
        private final Context c;
        private volatile boolean running;
        private Thread thread;

        VoskAsr(Context c) { this.c = c.getApplicationContext(); }

        @Override public String name() { return "vosk"; }

        @Override public void start(final Sink sink) {
            stop();
            running = true;
            thread = new Thread(new Runnable() {
                @Override public void run() {
                    AudioRecord rec = null;
                    try {
                        if (model == null) {
                            if (!ModelPack.ready(c)) {
                                VoiceService.sayFromAsr(Net.allowed(c)
                                        ? "نموذج اللغة مش منزّل. افتح التطبيق واضغط نزّل النموذج، أو قل: نزّل النموذج."
                                        : "نموذج اللغة مش موجود في هذه النسخة. ثبّت النسخة الكاملة مرة واحدة.");
                            }
                            File probe = new File(c.getFilesDir(), "model-ar");
                            if (!new File(probe, ".ok").exists() && !ModelPack.ready(c)) {
                                VoiceService.sayFromAsr("أفكّ نموذج اللغة العربي، أول مرة فقط، ممكن تأخذ دقيقة. استنى شوي.");
                            }
                            File dir = ModelPack.ensure(c, null);
                            File am = new File(dir, "am/final.mdl");
                            File graph = new File(dir, "graph/HCLr.fst");
                            Trace.log(c, "vosk model dir=" + dir.getAbsolutePath()
                                    + " am=" + am.exists() + " graph=" + graph.exists()
                                    + " files=" + (dir.list() == null ? -1 : dir.list().length));
                            if (!am.exists() || !graph.exists()) {
                                new File(dir, ".ok").delete();
                                Trace.log(c, "vosk model incomplete, unpacking again");
                                dir = ModelPack.ensure(c, null);
                            }
                            VoiceService.sayFromAsr("النموذج جاهز.");
                            model = new Model(dir.getAbsolutePath());
                        }
                        int rate = 16000;
                        int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                        int bufSize = Math.max(min, 32000);
                        rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate,
                                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize);
                        if (rec.getState() != AudioRecord.STATE_INITIALIZED) {
                            sink.onError("المايكروفون مشغول أو ممنوع");
                            return;
                        }
                        Recognizer r = new Recognizer(model, rate);
                        rec.startRecording();
                        byte[] buf = new byte[3200];
                        long began = System.currentTimeMillis();
                        long lastVoice = 0;
                        boolean heard = false;
                        while (running) {
                            int n = rec.read(buf, 0, buf.length);
                            if (n <= 0) continue;
                            if (r.acceptWaveForm(buf, n)) { heard = true; break; }
                            int amp = 0;
                            for (int i = 0; i + 1 < n; i += 2) amp = Math.max(amp, Math.abs((short) ((buf[i] & 0xff) | (buf[i + 1] << 8))));
                            long now = System.currentTimeMillis();
                            if (amp > 1200) { heard = true; lastVoice = now; }
                            if (heard && now - lastVoice > 900) break;
                            if (now - began > 14000) break;
                        }
                        String text = "";
                        String res = r.getFinalResult();
                        int i = res.indexOf("\"text\"");
                        if (i >= 0) {
                            int a = res.indexOf('"', i + 6);
                            int b = res.indexOf('"', a + 1);
                            if (a > 0 && b > a) text = res.substring(a + 1, b);
                        }
                        r.close();
                        if (text.trim().isEmpty()) sink.onError("ما سمعت شي");
                        else sink.onText(text);
                    } catch (Throwable t) {
                        Trace.log(c, "vosk failed: " + Trace.describe(t));
                        sink.onError("تعذّر فوسك: " + t.getClass().getSimpleName()
                                + (t.getMessage() == null ? "" : ": " + t.getMessage()));
                    } finally {
                        if (rec != null) { try { rec.stop(); rec.release(); } catch (Throwable ignored) { } }
                    }
                }
            }, "vosk");
            thread.start();
        }

        @Override public void stop() {
            running = false;
            Thread t = thread;
            thread = null;
            if (t != null) t.interrupt();
        }
    }

    // ---------------------------------------------------------------- whisper.cpp, behind a flag

    static final class WhisperAsr extends Asr {
        private final Context c;
        private final Prefs p;
        private volatile boolean running;

        WhisperAsr(Context c, Prefs p) { this.c = c.getApplicationContext(); this.p = p; }

        @Override public String name() { return "whisper"; }

        @Override public void start(final Sink sink) {
            if (!Whisper.available()) { sink.onError("ويسبر غير مثبت في هذه النسخة"); return; }
            if (!p.whisperEnabled() || p.whisperModel().isEmpty()) {
                sink.onError("ويسبر غير مفعّل أو النموذج غير موجود");
                return;
            }
            running = true;
            new Thread(new Runnable() {
                @Override public void run() {
                    AudioRecord rec = null;
                    try {
                        int rate = 16000;
                        int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                        rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate,
                                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 32000));
                        rec.startRecording();
                        List<Short> samples = new ArrayList<>();
                        byte[] buf = new byte[3200];
                        long began = System.currentTimeMillis();
                        long lastVoice = 0;
                        boolean heard = false;
                        while (running) {
                            int n = rec.read(buf, 0, buf.length);
                            if (n <= 0) continue;
                            for (int i = 0; i + 1 < n; i += 2) {
                                short s = (short) ((buf[i] & 0xff) | (buf[i + 1] << 8));
                                samples.add(s);
                            }
                            int amp = 0;
                            for (int i = 0; i + 1 < n; i += 2) amp = Math.max(amp, Math.abs((short) ((buf[i] & 0xff) | (buf[i + 1] << 8))));
                            long now = System.currentTimeMillis();
                            if (amp > 1200) { heard = true; lastVoice = now; }
                            if (heard && now - lastVoice > 900) break;
                            if (now - began > 14000) break;
                        }
                        float[] pcm = new float[samples.size()];
                        for (int i = 0; i < pcm.length; i++) pcm[i] = samples.get(i) / 32768f;
                        String text = Whisper.transcribe(p.whisperModel(), pcm);
                        if (text == null || text.trim().isEmpty()) sink.onError("ما سمعت شي");
                        else sink.onText(text);
                    } catch (Throwable t) {
                        sink.onError("تعذّر ويسبر: " + t.getClass().getSimpleName());
                    } finally {
                        if (rec != null) { try { rec.stop(); rec.release(); } catch (Throwable ignored) { } }
                    }
                }
            }, "whisper").start();
        }

        @Override public void stop() { running = false; }
    }
}
