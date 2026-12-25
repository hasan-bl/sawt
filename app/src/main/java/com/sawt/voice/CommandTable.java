package com.sawt.voice;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

/**
 * The intent layer. Everything he says is normalised, then mapped onto one of a closed set of
 * commands using alias sets and fuzzy comparison. All phrases live in commands.json so a phrasing
 * he invents can be added without touching code.
 */
public final class CommandTable {

    private static final class Alias {
        final String[] prefix;   // words before the target slot
        final boolean slot;      // alias ends with '*'
        final String exact;      // whole alias, normalised (used when slot == false)
        final String id;

        Alias(String id, String raw, boolean slot) {
            this.id = id;
            this.slot = slot;
            String norm = Arabic.normalize(raw);
            if (slot) {
                this.prefix = Arabic.words(norm);
                this.exact = null;
            } else {
                this.prefix = null;
                this.exact = norm;
            }
        }
    }

    private final List<Alias> aliases = new ArrayList<>();
    private final List<String> fillerWords = new ArrayList<>();
    private final List<String> targetLeads = new ArrayList<>();

    public CommandTable(String json) {
        Map<String, Object> root = Json.obj(Json.parse(json));
        Object cmds = root.get("commands");
        if (cmds instanceof List) {
            for (Object o : Json.arr(cmds)) {
                Map<String, Object> m = Json.obj(o);
                String id = Json.str(m, "id", "");
                if (id.isEmpty()) continue;
                for (String a : Json.strs(m, "aliases")) {
                    boolean slot = a.trim().endsWith("*");
                    String clean = slot ? a.trim().substring(0, a.trim().length() - 1).trim() : a.trim();
                    if (!clean.isEmpty()) aliases.add(new Alias(id, clean, slot));
                }
            }
        }
        fillerWords.addAll(Json.strs(root, "fillerWords"));
        targetLeads.addAll(Json.strs(root, "targetLeadWords"));
        // longest prefix first, so "دوس على" wins over "دوس"
        Collections.sort(aliases, new Comparator<Alias>() {
            @Override public int compare(Alias a, Alias b) {
                int la = a.slot ? a.prefix.length : 99;
                int lb = b.slot ? b.prefix.length : 99;
                return lb - la;
            }
        });
    }

    public List<String> fillerWords() { return fillerWords; }

    /** Splits a whole utterance into an ordered list of intents. Unmatched words are dropped. */
    public List<Match> parse(String utterance) {
        String norm = Arabic.normalize(utterance);
        String[] w = Arabic.words(norm);
        List<Match> out = new ArrayList<>();
        int p = 0;
        while (p < w.length) {
            Hit hit = matchAt(w, p);
            if (hit == null) { p++; continue; }
            out.add(hit.match);
            p = hit.end;
        }
        return out;
    }

    /** Best single intent for a whole utterance, or null. Used for yes/no and one-shot commands. */
    public Match matchWhole(String utterance) {
        String norm = Arabic.normalize(utterance);
        String[] w = Arabic.words(norm);
        if (w.length == 0) return null;
        Match best = null;
        for (Alias a : aliases) {
            if (a.slot) continue;
            int cap = Arabic.capFor(a.exact);
            int d = Arabic.distance(norm, a.exact, cap);
            if (d <= cap) {
                double score = 1.0 - (0.5 * d / Math.max(1, a.exact.length()));
                if (best == null || score > best.score) best = new Match(a.id, "", norm, score);
            }
        }
        if (best == null) {
            Hit h = matchAt(w, 0);
            if (h != null && h.end >= w.length) best = h.match;
        }
        return best;
    }

    private static final class Hit {
        final Match match;
        final int end;
        Hit(Match m, int end) { this.match = m; this.end = end; }
    }

    /** Words that open some command but are too common to mark where a target slot ends. */
    private static final java.util.Set<String> SOFT =
        new java.util.HashSet<>(java.util.Arrays.asList("ما", "من", "هو", "اي", "في", "لا", "شو", "بس", "هل", "عن", "قف"));

    private static final java.util.Set<String> CONFIRM_ONLY =
            new java.util.HashSet<>(java.util.Arrays.asList("yes", "no"));

    private Hit matchAt(String[] w, int p) {
        Hit best = null;
        for (Alias a : aliases) {
            if (CONFIRM_ONLY.contains(a.id)) continue;
            if (!a.slot) {
                int len = Arabic.words(a.exact).length;
                if (len == 0 || p + len > w.length) continue;
                String span = Arabic.join(w, p, p + len);
                int cap = Arabic.capFor(a.exact);
                int d = Arabic.distance(span, a.exact, cap);
                if (a.exact.length() < 5 && !span.equals(a.exact)) continue;
                if (d <= cap) {
                    double score = 1.0 - (0.5 * d / Math.max(1, a.exact.length())) + 0.05 * len;
                    if (best == null || score > best.match.score) {
                        best = new Hit(new Match(a.id, "", span, score), p + len);
                    }
                }
                continue;
            }
            int k = a.prefix.length;
            if (k == 0 || p + k > w.length) continue;
            boolean ok = true;
            int edits = 0;
            for (int j = 0; j < k; j++) {
                String want = a.prefix[j], got = w[p + j];
                if (wordEq(want, got)) continue;
                if (Arabic.distance(want, got, 1) <= 1) { edits++; continue; }
                ok = false;
                break;
            }
            if (!ok) continue;
            int end = targetEnd(w, p + k);
            String target = Arabic.join(w, p + k, end);
            double score = 1.0 - 0.1 * edits + 0.03 * k + (target.isEmpty() ? -0.2 : 0);
            if (best == null || score > best.match.score) {
                best = new Hit(new Match(a.id, cleanTarget(target), target, score), Math.max(end, p + k));
            }
        }
        return best;
    }

    private static String bare(String w) {
        return (w.length() > 3 && w.startsWith("ال")) ? w.substring(2) : w;
    }

    /** Equal, or equal once the definite article is set aside (المجموعة / مجموعة). */
    private static String bare2(String w) {
        String x = w;
        if (x.length() > 2 && x.charAt(0) == 'و') x = x.substring(1);
        return bare(x);
    }

    private static boolean wordEq(String a, String b) {
        return a.equals(b) || bare(a).equals(bare(b)) || bare2(a).equals(bare2(b));
    }

    /** The target slot runs until the next word that begins another command. */
    private int targetEnd(String[] w, int from) {
        for (int q = from; q < w.length; q++) {
            if (startsCommand(w, q)) return q;
        }
        return w.length;
    }

    private boolean startsCommand(String[] w, int q) {
        String word = w[q];
        if (word.equals("و") || word.equals("ثم") || word.equals("وبعدين") || word.equals("بعدها")) return true;
        String cand = word;
        if (word.length() > 2 && word.charAt(0) == 'و') cand = word.substring(1);
        for (Alias a : aliases) {
            String first = a.slot ? (a.prefix.length > 0 ? a.prefix[0] : "") : (Arabic.words(a.exact).length > 0 ? Arabic.words(a.exact)[0] : "");
            if (first.isEmpty()) continue;
            if (first.length() < 2 || SOFT.contains(first)) continue;
            if (wordEq(cand, first) || Arabic.distance(cand, first, 1) <= 1) return true;
        }
        return false;
    }

    /** Removes leading filler ("اسم", "برنامج", "ل") and connector words from a captured target. */
    public String cleanTarget(String target) {
        if (target == null || target.isEmpty()) return "";
        String[] w = Arabic.words(target);
        int i = 0;
        while (i < w.length && (w[i].equals("و") || fillerWords.contains(w[i]) || targetLeads.contains(w[i]))) i++;
        StringBuilder sb = new StringBuilder();
        for (int j = i; j < w.length; j++) {
            if (w[j].equals("و") && j == i) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(w[j]);
        }
        return sb.toString().trim();
    }
}
