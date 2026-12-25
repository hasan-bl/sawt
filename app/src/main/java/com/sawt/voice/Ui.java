package com.sawt.voice;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** Reading and clicking through the accessibility tree, the way a screen reader sees it. */
public final class Ui {

    private final AccessibilityService svc;
    private final List<String> unreadWords = new ArrayList<>();
    private final List<String> searchLabels = new ArrayList<>();
    private final List<String> sendLabels = new ArrayList<>();
    private final List<String> messageHints = new ArrayList<>();

    Ui(AccessibilityService svc) {
        this.svc = svc;
        try {
            Map<String, Object> root = Json.obj(Json.parse(VoiceService.readAsset(svc, "flows.json")));
            for (Object o : Json.arr(root.get("whatsapp"))) { }
            Map<String, Object> wa = Json.obj(root.get("whatsapp"));
            unreadWords.addAll(Json.strs(wa, "unreadWords"));
            searchLabels.addAll(Json.strs(wa, "searchLabels"));
            sendLabels.addAll(Json.strs(wa, "sendLabels"));
            messageHints.addAll(Json.strs(wa, "messageHints"));
        } catch (Throwable ignored) { }
        if (unreadWords.isEmpty()) unreadWords.add("غير مقروء");
        if (searchLabels.isEmpty()) searchLabels.add("بحث");
        if (sendLabels.isEmpty()) sendLabels.add("إرسال");
    }

    // ------------------------------------------------------------ tree walking

    private void collect(AccessibilityNodeInfo n, int depth, List<AccessibilityNodeInfo> out) {
        if (n == null || depth > 28 || out.size() > 900) return;
        out.add(n);
        for (int i = 0; i < n.getChildCount(); i++) collect(n.getChild(i), depth + 1, out);
    }

    public List<AccessibilityNodeInfo> all() {
        List<AccessibilityNodeInfo> out = new ArrayList<>();
        AccessibilityNodeInfo root = svc.getRootInActiveWindow();
        if (root != null) collect(root, 0, out);
        if (out.size() < 3) {
            for (android.accessibilityservice.AccessibilityServiceInfo info : svc.getServiceInfo() == null
                    ? new java.util.ArrayList<android.accessibilityservice.AccessibilityServiceInfo>()
                    : new java.util.ArrayList<android.accessibilityservice.AccessibilityServiceInfo>()) { }
        }
        return out;
    }

    static String text(AccessibilityNodeInfo n) {
        if (n == null) return "";
        CharSequence t = n.getText();
        CharSequence d = n.getContentDescription();
        String s = t != null ? t.toString().trim() : "";
        if (s.isEmpty() && d != null) s = d.toString().trim();
        return s;
    }

    static boolean visible(AccessibilityNodeInfo n) {
        if (n == null || !n.isVisibleToUser()) return false;
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        return r.width() > 0 && r.height() > 0;
    }

    // ------------------------------------------------------------ clicking

    public AccessibilityNodeInfo findByLabel(String target) {
        String q = Arabic.normalize(target);
        if (q.isEmpty()) return null;
        AccessibilityNodeInfo best = null;
        int bestScore = -1;
        for (AccessibilityNodeInfo n : all()) {
            String s = Arabic.normalize(text(n));
            if (s.isEmpty() || !visible(n)) continue;
            int score = -1;
            if (s.equals(q)) score = 100;
            else if (s.contains(q)) score = 80 - Math.min(20, s.length() - q.length());
            else if (q.contains(s) && s.length() > 2) score = 60;
            else if (Arabic.similar(s, q)) score = 50;
            if (score < 0) continue;
            if (n.isClickable()) score += 15;
            if (score > bestScore) { bestScore = score; best = n; }
        }
        return bestScore >= 50 ? best : null;
    }

    public boolean click(AccessibilityNodeInfo n) {
        if (n == null) return false;
        AccessibilityNodeInfo cur = n;
        for (int i = 0; i < 6 && cur != null; i++) {
            if (cur.isClickable() && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true;
            cur = cur.getParent();
        }
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        if (r.width() <= 0 || r.height() <= 0) return false;
        Path p = new Path();
        p.moveTo(r.centerX(), r.centerY());
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, 60)).build();
        return svc.dispatchGesture(g, null, null);
    }

    public boolean setText(AccessibilityNodeInfo n, String value) {
        if (n == null) return false;
        android.os.Bundle b = new android.os.Bundle();
        b.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
        return n.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b);
    }

    public AccessibilityNodeInfo findEditText() {
        List<AccessibilityNodeInfo> all = all();
        // 1. a real editable field
        for (AccessibilityNodeInfo n : all) {
            if (!visible(n)) continue;
            if (n.isEditable() || "android.widget.EditText".equals(String.valueOf(n.getClassName()))) return n;
        }
        // 2. hint or description that names a message box
        for (AccessibilityNodeInfo n : all) {
            if (!visible(n)) continue;
            String s = Arabic.normalize(text(n));
            if (s.isEmpty()) continue;
            for (String hint : messageHints) {
                String h = Arabic.normalize(hint);
                if (!h.isEmpty() && (s.equals(h) || s.contains(h))) return n;
            }
        }
        // 3. the ids WhatsApp and Telegram use
        for (AccessibilityNodeInfo n : all) {
            if (!visible(n)) continue;
            String id = n.getViewIdResourceName();
            if (id == null) continue;
            String low = id.toLowerCase();
            if (low.endsWith(":id/entry") || low.endsWith(":id/input") || low.contains("message_field")
                    || low.contains("chat_input") || low.endsWith(":id/edt_message")) return n;
        }
        // 4. last resort: a clickable, focusable box in the bottom fifth of the screen
        int height = android.content.res.Resources.getSystem().getDisplayMetrics().heightPixels;
        AccessibilityNodeInfo lowest = null;
        Rect r = new Rect();
        for (AccessibilityNodeInfo n : all) {
            if (!visible(n)) continue;
            if (!n.isClickable() && !n.isFocusable()) continue;
            n.getBoundsInScreen(r);
            if (r.top < height * 0.75) continue;
            if (lowest == null) { lowest = n; continue; }
            Rect lr = new Rect();
            lowest.getBoundsInScreen(lr);
            if (r.top > lr.top) lowest = n;
        }
        return lowest;
    }

    public String currentPackage() {
        AccessibilityNodeInfo root = svc.getRootInActiveWindow();
        if (root == null || root.getPackageName() == null) return "";
        return root.getPackageName().toString();
    }

    /** Writes the visible tree into the log, so a failed step can be diagnosed from his report. */
    public void dumpTree(String tag) {
        StringBuilder sb = new StringBuilder();
        List<AccessibilityNodeInfo> all = all();
        for (AccessibilityNodeInfo n : all) {
            String s = text(n);
            if (s.isEmpty()) continue;
            sb.append('[').append(String.valueOf(n.getClassName()).replace("android.widget.", ""));
            if (n.isClickable()) sb.append('*');
            if (n.isEditable()) sb.append('E');
            String id = n.getViewIdResourceName();
            if (id != null) sb.append('#').append(id.substring(id.indexOf('/') + 1));
            sb.append("] ").append(s).append(" | ");
            if (sb.length() > 3500) break;
        }
        Trace.log(svc, "tree(" + tag + ") " + all.size() + " nodes: " + sb);
    }

    // ------------------------------------------------------------ reading

    public String readScreen() {
        LinkedHashSet<String> lines = new LinkedHashSet<>();
        for (AccessibilityNodeInfo n : all()) {
            if (!visible(n)) continue;
            String s = text(n);
            if (s.isEmpty() || s.length() > 400) continue;
            lines.add(s);
            if (lines.size() > 60) break;
        }
        if (lines.isEmpty()) return "الشاشة فاضية، ما في شي مقروء";
        StringBuilder sb = new StringBuilder();
        int count = 0;
        for (String l : lines) {
            if (sb.length() + l.length() > 900) break;
            if (sb.length() > 0) sb.append(". ");
            sb.append(l);
            count++;
        }
        return sb.toString();
    }

    public String title() {
        AccessibilityNodeInfo root = svc.getRootInActiveWindow();
        if (root == null) return "";
        CharSequence p = root.getPackageName();
        String pkg = p == null ? "" : p.toString();
        List<AccessibilityNodeInfo> all = all();
        for (AccessibilityNodeInfo n : all) {
            if (!visible(n)) continue;
            String cls = String.valueOf(n.getClassName());
            if (cls.contains("Toolbar") || cls.contains("TextView")) {
                String s = text(n);
                if (!s.isEmpty() && s.length() < 60) return s;
            }
        }
        return pkg;
    }

    /** Names of conversations carrying an unread marker, in screen order, without repeats. */
    public List<String> unreadChats() {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        List<AccessibilityNodeInfo> all = all();
        for (int i = 0; i < all.size(); i++) {
            AccessibilityNodeInfo n = all.get(i);
            if (!visible(n)) continue;
            String s = Arabic.normalize(text(n));
            if (s.isEmpty()) continue;
            boolean marked = false;
            for (String w : unreadWords) if (s.contains(Arabic.normalize(w))) { marked = true; break; }
            if (!marked) continue;
            AccessibilityNodeInfo row = n;
            for (int up = 0; up < 6 && row != null; up++) {
                if (row.isClickable()) break;
                row = row.getParent();
            }
            String name = firstTitleIn(row);
            if (name != null && !name.isEmpty()) names.add(name);
        }
        if (names.isEmpty()) {
            // fall back: rows that carry a bare number badge
            for (AccessibilityNodeInfo n : all) {
                if (!visible(n)) continue;
                String s = text(n);
                if (s.isEmpty() || s.length() > 3 || !s.matches("[0-9٠-٩]+")) continue;
                AccessibilityNodeInfo row = n;
                for (int up = 0; up < 6 && row != null; up++) {
                    if (row.isClickable()) break;
                    row = row.getParent();
                }
                String name = firstTitleIn(row);
                if (name != null && !name.isEmpty()) names.add(name);
            }
        }
        return new ArrayList<>(names);
    }

    private String firstTitleIn(AccessibilityNodeInfo row) {
        if (row == null) return null;
        List<AccessibilityNodeInfo> nodes = new ArrayList<>();
        collect(row, 0, nodes);
        for (AccessibilityNodeInfo n : nodes) {
            String s = text(n);
            if (s.length() >= 2 && s.length() <= 60) return s;
        }
        return null;
    }

    /** Visible message lines of the open chat, in order, timestamps dropped. */
    public List<String> messages() {
        List<String> out = new ArrayList<>();
        String last = "";
        for (AccessibilityNodeInfo n : all()) {
            if (!visible(n)) continue;
            String s = text(n);
            if (s.isEmpty() || s.length() > 500) continue;
            if (s.matches("[0-9٠-٩]{1,2}:[0-9٠-٩]{2}(\\s*(ص|م|AM|PM))?")) continue;
            if (s.equals(last)) continue;
            out.add(s);
            last = s;
        }
        return out;
    }

    public boolean openChat(String name) {
        for (String label : searchLabels) {
            AccessibilityNodeInfo s = findByLabel(label);
            if (s != null && click(s)) break;
        }
        AccessibilityNodeInfo field = findEditText();
        if (field == null) return false;
        if (!setText(field, name)) return false;
        AccessibilityNodeInfo hit = findByLabel(name);
        return hit != null && click(hit);
    }

    // ------------------------------------------------------------ waiting, for step verification

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { }
    }

    /** Waits until the screen really belongs to the package we asked for. */
    public boolean waitForPackage(String pkg, long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            AccessibilityNodeInfo root = svc.getRootInActiveWindow();
            if (root != null && root.getPackageName() != null && pkg.contentEquals(root.getPackageName())) return true;
            sleep(200);
        }
        return false;
    }

    public boolean waitForInput(long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            if (findEditText() != null) return true;
            sleep(200);
        }
        return false;
    }

    public boolean waitForText(String text, long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            if (findByLabel(text) != null) return true;
            sleep(200);
        }
        return false;
    }

    public boolean waitForInputEmpty(long timeoutMs) {
        long end = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < end) {
            AccessibilityNodeInfo f = findEditText();
            if (f == null) return false;
            CharSequence t = f.getText();
            if (t == null || t.toString().trim().isEmpty()) return true;
            sleep(250);
        }
        return false;
    }

    public boolean pressSearch() {
        for (String label : searchLabels) {
            AccessibilityNodeInfo s = findByLabel(label);
            if (s != null && click(s)) return true;
        }
        return false;
    }

    public boolean pressSend() {
        for (String label : sendLabels) {
            AccessibilityNodeInfo s = findByLabel(label);
            if (s != null && click(s)) return true;
        }
        return false;
    }
}
