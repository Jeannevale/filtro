package com.vale.filtrotinder;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Regole lette da rules.json su GitHub Pages: cambiandole lì, l'app si aggiorna
 * al prossimo "Avvia" senza reinstallare nulla.
 */
final class Rules {
    String[] infoHints = {"open profile", "apri profilo", "profil öffnen", "show profile", "more info", "info", "expand"};
    String[] infoIdHints = {"info", "expand"};
    String[] jobLabels = {"lavoro", "professione", "job", "beruf", "arbeit", "work"};
    Pattern jobLine = Pattern.compile("(?i)(\\blavora\\b|\\bpresso\\b|\\barbeitet\\b|\\bbei\\b|\\bworks?\\b|\\bat\\b|@)");
    int jobLineMaxLen = 60;
    String[] stopWords = {"it's a match", "è un match", "es ist ein match", "out of likes", "keine likes mehr", "like esauriti"};
    String[] nopeNames = {"nope", "no", "pass", "passen", "nein", "passa", "dislike", "gefällt mir nicht", "non mi piace"};
    String[] likeNames = {"like", "gefällt mir", "mi piace"};
    String[] nopeIds = {"gamepad_pass_button", "gamepad_nope_button", "pass_button", "nope_button"};
    String[] likeIds = {"gamepad_like_button", "like_button"};
    String[] closeNames = {"no thanks", "no, thanks", "not now", "maybe later", "close", "dismiss", "nein danke", "nein, danke",
            "nicht jetzt", "vielleicht später", "später", "schließen", "no grazie", "no, grazie", "non ora", "forse più tardi", "più tardi", "chiudi"};
    boolean askIfNoJob = true;

    long stepMin = 2200, stepMax = 8700;
    double distractProb = 0.15;
    long distractMin = 8000, distractMax = 33000;
    int breakEveryMin = 12, breakEveryMax = 25;
    long breakMinMs = 90_000, breakMaxMs = 270_000;
    int sessionMin = 40, sessionMax = 70;
    long swipeMsMin = 170, swipeMsMax = 640;
    long readMin = 1400, readMax = 3800;

    JSONObject defaultKeywords = new JSONObject();

    /** Scarica rules.json (con ripiego sull'ultima copia salvata). Da chiamare fuori dal thread principale. */
    static Rules load(Context c) {
        String json = null;
        try {
            URL u = new URL(Store.BASE_URL + "rules.json?t=" + System.currentTimeMillis());
            HttpURLConnection con = (HttpURLConnection) u.openConnection();
            con.setConnectTimeout(6000);
            con.setReadTimeout(6000);
            con.setUseCaches(false);
            if (con.getResponseCode() == 200) {
                try (InputStream in = con.getInputStream()) {
                    ByteArrayOutputStream bo = new ByteArrayOutputStream();
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
                    json = bo.toString("UTF-8");
                }
                Store.put(c, Store.RULES, json);
            }
            con.disconnect();
        } catch (Exception ignored) { }
        if (json == null) json = Store.get(c, Store.RULES);
        Rules r = new Rules();
        if (!json.isEmpty()) {
            try { r.apply(new JSONObject(json)); } catch (Exception ignored) { }
        }
        return r;
    }

    private void apply(JSONObject o) throws Exception {
        infoHints = arr(o, "infoHints", infoHints);
        infoIdHints = arr(o, "infoIdHints", infoIdHints);
        nopeNames = arr(o, "nopeNames", nopeNames);
        likeNames = arr(o, "likeNames", likeNames);
        nopeIds = arr(o, "nopeIds", nopeIds);
        likeIds = arr(o, "likeIds", likeIds);
        closeNames = arr(o, "closeNames", closeNames);
        jobLabels = arr(o, "jobLabels", jobLabels);
        if (o.has("jobLineRegex")) jobLine = Pattern.compile(o.getString("jobLineRegex"));
        jobLineMaxLen = o.optInt("jobLineMaxLen", jobLineMaxLen);
        stopWords = arr(o, "stopWords", stopWords);
        askIfNoJob = o.optBoolean("askIfNoJob", askIfNoJob);

        JSONObject t = o.optJSONObject("timing");
        if (t != null) {
            stepMin = t.optLong("stepMinMs", stepMin);
            stepMax = t.optLong("stepMaxMs", stepMax);
            distractProb = t.optDouble("distractProb", distractProb);
            distractMin = t.optLong("distractMinMs", distractMin);
            distractMax = t.optLong("distractMaxMs", distractMax);
            breakEveryMin = t.optInt("breakEveryMin", breakEveryMin);
            breakEveryMax = t.optInt("breakEveryMax", breakEveryMax);
            breakMinMs = t.optLong("breakMinMs", breakMinMs);
            breakMaxMs = t.optLong("breakMaxMs", breakMaxMs);
            sessionMin = t.optInt("sessionMin", sessionMin);
            sessionMax = t.optInt("sessionMax", sessionMax);
            swipeMsMin = t.optLong("swipeMsMin", swipeMsMin);
            swipeMsMax = t.optLong("swipeMsMax", swipeMsMax);
            readMin = t.optLong("readMinMs", readMin);
            readMax = t.optLong("readMaxMs", readMax);
        }
        JSONObject dk = o.optJSONObject("defaultKeywords");
        if (dk != null) defaultKeywords = dk;
    }

    private static String[] arr(JSONObject o, String k, String[] def) throws Exception {
        JSONArray a = o.optJSONArray(k);
        if (a == null) return def;
        String[] out = new String[a.length()];
        for (int i = 0; i < a.length(); i++) out[i] = a.getString(i).toLowerCase(Locale.ROOT);
        return out;
    }

    /** Parole chiave di Vale (salvate sul telefono) oppure quelle di partenza di rules.json. */
    List<String> keywords(Context c) {
        JSONObject src = defaultKeywords;
        String saved = Store.get(c, Store.KEYWORDS);
        if (!saved.isEmpty()) {
            try { src = new JSONObject(saved); } catch (Exception ignored) { }
        }
        List<String> out = new ArrayList<>();
        Iterator<String> it = src.keys();
        while (it.hasNext()) {
            JSONArray a = src.optJSONArray(it.next());
            if (a == null) continue;
            for (int i = 0; i < a.length(); i++) {
                String w = a.optString(i, "").trim();
                if (!w.isEmpty()) out.add(w);
            }
        }
        return out;
    }
}
