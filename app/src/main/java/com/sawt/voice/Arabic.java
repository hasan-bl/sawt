package com.sawt.voice;

/** Arabic text normalisation and fuzzy comparison. No Android dependency: unit-testable on the JVM. */
public final class Arabic {
    private Arabic() {}

    public static String normalize(String in) {
        if (in == null) return "";
        StringBuilder sb = new StringBuilder(in.length());
        for (int i = 0; i < in.length(); i++) {
            char c = in.charAt(i);
            if (c >= 0x064B && c <= 0x065F) continue;   // harakat
            if (c == 0x0670) continue;                  // superscript alef
            if (c == 0x0640) continue;                  // tatweel
            if (c >= 0x06D6 && c <= 0x06ED) continue;   // quranic marks
            if (c >= 0x0660 && c <= 0x0669) { sb.append((char) ('0' + (c - 0x0660))); continue; }
            if (c >= 0x06F0 && c <= 0x06F9) { sb.append((char) ('0' + (c - 0x06F0))); continue; }
            switch (c) {
                case 'أ': case 'إ': case 'آ': case 'ٱ': case 'ٲ': case 'ٳ': c = 'ا'; break;
                case 'ى': case 'ئ': case 'ي': case 'ی': c = 'ي'; break;
                case 'ؤ': c = 'و'; break;
                case 'ة': c = 'ه'; break;
                case 'ک': c = 'ك'; break;
                case 'گ': c = 'ك'; break;
                case 'ڤ': c = 'ف'; break;
                case 'پ': c = 'ب'; break;
                case 'چ': c = 'ج'; break;
                default: break;
            }
            if (Character.isLetterOrDigit(c)) sb.append(c);
            else if (c == '\u200c' || c == '\u200d' || c == '\u200e' || c == '\u200f') continue;
            else sb.append(' ');
        }
        // collapse spaces
        String s = sb.toString().replaceAll(" +", " ").trim();
        return s;
    }

    public static String[] words(String normalized) {
        if (normalized.isEmpty()) return new String[0];
        return normalized.split(" ");
    }

    public static String join(String[] w, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to && i < w.length; i++) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(w[i]);
        }
        return sb.toString();
    }

    /** Levenshtein distance, capped: returns cap+1 once it is certain the distance exceeds cap. */
    public static int distance(String a, String b, int cap) {
        int n = a.length(), m = b.length();
        if (Math.abs(n - m) > cap) return cap + 1;
        int[] prev = new int[m + 1], cur = new int[m + 1];
        for (int j = 0; j <= m; j++) prev[j] = j;
        for (int i = 1; i <= n; i++) {
            cur[0] = i;
            int best = cur[0];
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= m; j++) {
                int cost = (ca == b.charAt(j - 1)) ? 0 : 1;
                int v = Math.min(Math.min(prev[j] + 1, cur[j - 1] + 1), prev[j - 1] + cost);
                cur[j] = v;
                if (v < best) best = v;
            }
            if (best > cap) return cap + 1;
            int[] t = prev; prev = cur; cur = t;
        }
        return prev[m];
    }

    public static int capFor(String s) {
        int n = s.length();
        if (n <= 6) return 1;
        if (n <= 12) return 2;
        return 3;
    }

    public static boolean similar(String a, String b) {
        if (a.equals(b)) return true;
        int cap = Math.min(capFor(a), capFor(b));
        return distance(a, b, cap) <= cap;
    }
}
