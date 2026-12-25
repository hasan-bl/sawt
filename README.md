# مساعدي — Sawt (com.sawt.voice)

Arabic, fully offline voice control for a blind Android user. Separate app from «إبصار» (BasiraPhone), same build discipline: fixed signing key per app, increasing versionCode, source committed beside every release.

## What it does
- Press to talk: headset/media button, persistent notification action, quick-settings tile, floating bubble.
- Closed command set executed through an AccessibilityService: open an app by spoken name, click a control by its spoken label, read the current screen, read unread chats, read messages one at a time («التالي» / «أعد» / «توقف»), volume up/down/mute, torch on/off, back, home, notifications, help, stop.
- Sending to the open chat, behind a spoken read-back checkpoint («نعم» / «لا»), on by default.
- Feedback goes through TYPE_ANNOUNCEMENT so the user's own screen reader speaks it. No second TTS voice.
- **No INTERNET permission.** Enforced by the manifest, checked with `aapt2 dump permissions` on the signed APK.

## Recognition
Three backends behind one interface (`Asr.java`), chosen at runtime:
1. `android` — SpeechRecognizer with `EXTRA_PREFER_OFFLINE`, locale `ar`, `createOnDeviceSpeechRecognizer` on API 33+ when available.
2. `vosk` — Vosk `vosk-model-ar-mgb2-0.4`, full vocabulary, bundled in assets and unpacked once into app storage.
3. `whisper` — whisper.cpp through JNI. Wired but not compiled in this build; the backend says «ويسبر غير مثبت في هذه النسخة».

Device capability (RAM, cores, Android version, on-device recogniser availability) is measured at runtime and the choice is spoken in Arabic.

## Intent layer
`commands.json` holds every alias. `Arabic.java` normalises (diacritics, tatweel, alef/ya/ta-marbuta, digits); `CommandTable.java` does alias plus Levenshtein matching and left-to-right compound splitting, so one utterance can carry several intents. `apps.json` maps spoken app names to packages and settings actions. `flows.json` holds the per-app UI labels used by the reading heuristics. No phrasing change needs a code change.

Acceptance test, four real transcripts from the user, run on the JVM against the same classes the app loads:
1. «افتح إمكانية الوصول وقم بتشغيل توك باك» → open_app(accessibility settings), enable_screen_reader.
2. «افتح برنامج واتساب للاعمال وابحث عن اسم فادي شعبان وارسل اليها …» → open_app, search, send_message with the full text.
3. «افتح برنامج تليجرام وافتح المجموعة قرآن واقرا لي الرسائل الغير مقروءة واحدة واحدة» → open_app, open_chat, read_unread.
4. «افتح برنامج واتساب واقرا لي الدردشات الغير مقروءة … ما اسمه؟ اقرأ كل الرسائل» → open_app, read_unread, what_name, read_all_messages.
«قم بفتح واتساب» and «بدي واتساب» both land on open_app.

## Error log
Every spoken line, including every failure reason, is written to `files/trace.log` with a timestamp, next to the recognised text and the matched intent. «أرسل السجل» opens the system share sheet with the file attached through `TraceProvider` (authority `com.sawt.voice.trace`, not exported, read only, that one file). Without INTERNET permission the log never leaves the phone on its own.

## Build
No Gradle: aapt2 → javac (JDK 21, source/target 17) → d8 → zip assets and libs → zipalign → apksigner. compileSdk 36, targetSdk 36, minSdk 29, arm64-v8a only.

The 318 MB Vosk model is not committed. Fetch it, check it, then build:

```
curl -L -o app/src/main/assets/model-ar.zip https://alphacephei.com/vosk/models/vosk-model-ar-mgb2-0.4.zip
sha256sum app/src/main/assets/model-ar.zip   # 763dfd07b861abba1adee14b1e9da19ba5afb9532bc777dbcb3c840f1dcfff7c
./build.sh 1 1.0.0 yes Sawt-1.0.0.apk        # install build, model inside
./build.sh 2 1.1.0 no  Sawt-1.1.0.apk        # update build, no model asset
```

Every release asset is built from a clean clone of the pushed commit, not from a working tree. Zip timestamps make the outer APK hash differ between runs; the payload (classes.dex, assets, manifest, libs) is what is reproducible and what was compared.

## Versions
- 1.0.0 (versionCode 1): model bundled in assets. The build to install first.
- 1.1.0 (versionCode 2): no model asset, ~9 MB. Works only after 1.0.0 has unpacked the model into app storage; ModelPack prefers `files/model-ar` and only unpacks assets when that copy is missing.

## Pending
- whisper.cpp native library not compiled in.
- Reading heuristics (unread rows, message order) untested against real WhatsApp and Telegram trees. «اسرد الشجرة» writes the tree into the log for tuning.
