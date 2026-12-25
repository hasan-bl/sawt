package com.sawt.voice;

/** One recognised intent: which command, what it applies to, and how sure the matcher was. */
public final class Match {
    public final String id;
    public final String target;
    public final String text;
    public final double score;

    public Match(String id, String target, String text, double score) {
        this.id = id;
        this.target = target == null ? "" : target;
        this.text = text == null ? "" : text;
        this.score = score;
    }

    @Override public String toString() {
        return id + (target.isEmpty() ? "" : "[" + target + "]") + (text.isEmpty() ? "" : "{" + text + "}") + " " + score;
    }
}
