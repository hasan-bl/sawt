package com.sawt.voice;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Installed apps by the name he says, plus the spoken names in apps.json. */
public final class Apps {

    private final Context c;
    private final List<String> labels = new ArrayList<>();
    private final List<String> packages = new ArrayList<>();
    private final List<String> aliasNames = new ArrayList<>();
    private final List<String> aliasTargets = new ArrayList<>();
    private final Map<String, String> actions = new HashMap<>();

    public Apps(Context c) {
        this.c = c.getApplicationContext();
        index();
        loadAliases();
    }

    private void index() {
        PackageManager pm = c.getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN);
        main.addCategory(Intent.CATEGORY_LAUNCHER);
        List<ResolveInfo> all = pm.queryIntentActivities(main, 0);
        for (ResolveInfo ri : all) {
            labels.add(Arabic.normalize(String.valueOf(ri.loadLabel(pm))));
            packages.add(ri.activityInfo.packageName);
        }
    }

    private void loadAliases() {
        try {
            String json = VoiceService.readAsset(c, "apps.json");
            Map<String, Object> root = Json.obj(Json.parse(json));
            for (Object o : Json.arr(root.get("apps"))) {
                Map<String, Object> m = Json.obj(o);
                String pkg = Json.str(m, "package", "");
                String act = Json.str(m, "action", "");
                for (String n : Json.strs(m, "names")) {
                    aliasNames.add(Arabic.normalize(n));
                    aliasTargets.add(pkg.isEmpty() ? act : pkg);
                    if (!act.isEmpty()) actions.put(Arabic.normalize(n), act);
                }
            }
        } catch (Throwable ignored) { }
    }

    /** Returns a package name or a settings action string, or null. */
    public String resolve(String spoken) {
        String q = Arabic.normalize(spoken);
        if (q.isEmpty()) return null;
        for (int i = 0; i < aliasNames.size(); i++) {
            if (Arabic.similar(q, aliasNames.get(i))) return aliasTargets.get(i);
        }
        int best = -1;
        int bestD = 99;
        for (int i = 0; i < labels.size(); i++) {
            String l = labels.get(i);
            if (l.equals(q)) return packages.get(i);
            int d = Arabic.distance(q, l, Arabic.capFor(l));
            if (d < bestD) { bestD = d; best = i; }
        }
        if (best >= 0 && bestD <= Arabic.capFor(labels.get(best))) return packages.get(best);
        for (int i = 0; i < labels.size(); i++) {
            String l = labels.get(i);
            if (l.contains(q) || q.contains(l)) return packages.get(i);
        }
        return null;
    }

    public String labelOf(String pkg) {
        for (int i = 0; i < packages.size(); i++) if (packages.get(i).equals(pkg)) return labels.get(i);
        return pkg;
    }

    public boolean isLauncherPackage(String pkg) {
        return packages.contains(pkg);
    }
}
