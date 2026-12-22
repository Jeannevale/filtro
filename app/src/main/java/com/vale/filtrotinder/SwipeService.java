package com.vale.filtrotinder;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Servizio di accessibilità: agisce solo dentro Tinder e solo dopo "Avvia".
 * Swipe a sinistra automatici; ogni like passa dalla conferma di Vale.
 * Le regole (parole, tempi, come trovare il lavoro) arrivano da rules.json.
 */
public class SwipeService extends AccessibilityService {

    static volatile SwipeService instance;
    private static final String TINDER = "com.tinder";

    private static final Pattern NAME_AGE = Pattern.compile("^\\p{L}[\\p{L} .'’-]{0,30},?\\s+(1[89]|[2-9]\\d)(,.*)?$");
    private static final Pattern NAME = Pattern.compile("^\\p{L}[\\p{L} .'’-]{0,30},?$");
    private static final Pattern AGE = Pattern.compile("^,?\\s*(1[89]|[2-9]\\d)$");

    private final Random rnd = new Random();
    private Rules rules = new Rules();
    private List<String> keywords = new ArrayList<>();
    private Handler h;
    private WindowManager wm;
    private LinearLayout panel;
    private WindowManager.LayoutParams panelLp;
    private boolean dragging, infoInProfile;
    private int cancels, recoveries, errors, blanks, gen;
    private long dueAt;                 // quando è previsto il prossimo passo: se passa da troppo, si riparte
    private String stuckSig = "";
    private final java.util.ArrayDeque<String> events = new java.util.ArrayDeque<>();
    private TextView status;
    private Button bLike, bNo, bPause;

    private boolean running, awaiting, profileOpen, decided, lastRight, retrying, rechecked;
    private int seen, liked, left, sessionMax, nextBreakAt, sameSig, waits, stableTries, mismatches;
    private String lastSig = "", pendingSig = "", person = null;

    // ------------------------------------------------------------------ ciclo di vita

    @Override
    protected void onServiceConnected() {
        instance = this;
        h = new Handler(Looper.getMainLooper());
        wm = getSystemService(WindowManager.class);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent event) { /* ciclo a tempo */ }

    @Override public void onInterrupt() { stopRun("interrotto dal sistema"); }

    @Override
    public void onDestroy() {
        instance = null;
        if (h != null) h.removeCallbacksAndMessages(null);
        hidePanel();
        super.onDestroy();
    }

    // ------------------------------------------------------------------ avvio / stop

    void startRun() {
        h.removeCallbacksAndMessages(null);
        showPanel();
        setDecisionVisible(false);
        bPause.setText("⏸");
        say("Carico le regole…");
        new Thread(() -> {
            Rules r = Rules.load(this);
            h.post(() -> begin(r));
        }).start();
    }

    private void begin(Rules r) {
        rules = r;
        keywords = rules.keywords(this);
        running = true;
        awaiting = false;
        profileOpen = false;
        seen = liked = left = sameSig = waits = 0;
        lastSig = "";
        decided = retrying = rechecked = false;
        pendingSig = "";
        stableTries = mismatches = 0;
        sessionMax = nextStop();
        nextBreakAt = nextBreakGap();
        say("Apro Tinder…  ·  " + keywords.size() + " parole chiave");
        cancels = recoveries = errors = blanks = 0;
        log("avvio");
        startWatchdog();
        saveStats("in corso");

        openTinder();
        later(this::step, between(3000, 5500));
    }

    private void openTinder() {
        Intent i = getPackageManager().getLaunchIntentForPackage(TINDER);
        if (i != null) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        }
    }

    private void resume() {
        running = true;
        awaiting = false;
        profileOpen = false;
        sameSig = waits = 0;
        lastSig = "";
        decided = retrying = rechecked = false;
        pendingSig = "";
        stableTries = mismatches = 0;
        bPause.setText("⏸");
        setDecisionVisible(false);
        sessionMax = nextStop();
        say("Riprendo…  ·  " + counts());
        cancels = recoveries = errors = blanks = 0;
        log("ripresa");
        startWatchdog();
        saveStats("in corso");
        later(this::step, between(1500, 3500));
    }

    /** Se un passo previsto non arriva (es. Android non conferma lo swipe), fa ripartire il giro. */
    private void startWatchdog() {
        dueAt = android.os.SystemClock.uptimeMillis() + 10000;
        h.postDelayed(new Runnable() {
            @Override public void run() {
                if (!running) return;
                if (!awaiting && android.os.SystemClock.uptimeMillis() > dueAt + 6000) {
                    log("passo mai arrivato, riparto");
                    h.removeCallbacksAndMessages(null);
                    gen++;
                    dragging = false;
                    forget();
                    later(SwipeService.this::step, 300);
                }
                h.postDelayed(this, 2000);
            }
        }, 2000);
    }

    /** Dimentica la persona corrente: al prossimo passo si rilegge tutto da capo. */
    private void forget() {
        lastSig = pendingSig = "";
        stableTries = sameSig = 0;
        decided = retrying = rechecked = profileOpen = false;
    }

    /** Bloccato: chiude l'eventuale finestra di Tinder e ricomincia; si ferma solo dopo 3 tentativi inutili. */
    private void recover(String why) {
        log("bloccato: " + why);
        saveDump();
        if (++recoveries > 3) {
            recoveries = 0;
            buzz();
            if ("1".equals(Store.setting(this, "askSound", "1"))) Sound.play(this);
            stopRun(why + ". Guarda cosa c'è sullo schermo, poi ▶");
            return;
        }
        say("Provo a sbloccarmi (" + recoveries + "/3)…");
        stuckSig = lastSig;
        forget();
        AccessibilityNodeInfo root = tinderRoot();
        AccessibilityNodeInfo close = root == null ? null : findClose(root, 0);
        if (close != null) { log("chiudo la finestra"); click(close); }
        else if (root != null) { log("premo Indietro"); performGlobalAction(GLOBAL_ACTION_BACK); }
        later(this::step, between(900, 1400));
    }

    /** Solo pulsanti che rifiutano o chiudono, a nome esatto: mai acquisti o conferme. */
    private AccessibilityNodeInfo findClose(AccessibilityNodeInfo n, int depth) {
        if (n == null || depth > 60) return null;
        String d = n.getContentDescription() == null ? "" : n.getContentDescription().toString().toLowerCase(Locale.ROOT).trim();
        String t = n.getText() == null ? "" : n.getText().toString().toLowerCase(Locale.ROOT).trim();
        if (n.isVisibleToUser() && (equalsAny(d, rules.closeNames) || equalsAny(t, rules.closeNames))) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo f = findClose(n.getChild(i), depth + 1);
            if (f != null) return f;
        }
        return null;
    }

    /** Registro degli ultimi eventi, senza nomi né bio: finisce in testa alla diagnosi. */
    private void log(String s) {
        if (events.size() >= 40) events.removeFirst();
        events.addLast(new java.text.SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(new java.util.Date()) + " " + s);
    }

    private void stopRun(String why) {
        gen++;
        log("fermo: " + why);
        running = false;
        awaiting = false;
        if (h != null) h.removeCallbacksAndMessages(null);
        if (panel != null) {
            setDecisionVisible(false);
            bPause.setText("▶");
            say("Fermo: " + why + "  ·  " + counts());
        }
        saveStats("fermo: " + why);
    }

    // ------------------------------------------------------------------ passo principale

    private void step() {
        if (!running || awaiting) return;

        AccessibilityNodeInfo root = tinderRoot();
        if (root == null) {
            waits++;
            if (waits == 2) saveDump();
            if (waits == 3 || waits == 9) {
                log("Tinder non davanti, lo riapro");
                say("Tinder non è davanti: lo riapro…");
                openTinder();
            } else if (waits > 15) {
                stopRun("non vedo Tinder: aprilo e premi ▶");
                return;
            } else say("Aspetto Tinder sulla pagina degli swipe…");
            later(this::step, between(900, 1400));
            return;
        }
        waits = 0;

        List<String> lines = texts(root);
        boolean stop = false;
        for (String l : lines) if (l.length() <= 45 && containsAny(l.toLowerCase(Locale.ROOT), rules.stopWords)) stop = true;
        if (stop) {
            buzz();
            stopRun("match o like finiti: guarda tu");
            return;
        }
        if (lines.isEmpty()) {
            if (++blanks >= 4) { blanks = 0; recover("non leggo nessun testo"); return; }
            say("Aspetto che Tinder carichi…");
            later(this::step, between(900, 1400));
            return;
        }
        blanks = 0;

        String sig = signature(lines);
        // Agisce solo quando due letture di fila mostrano la stessa persona (animazione finita).
        if (!sig.equals(pendingSig) && stableTries < 4) {
            pendingSig = sig;
            stableTries++;
            later(this::step, between(250, 400));
            return;
        }
        pendingSig = "";
        stableTries = 0;
        person = personOf(lines);
        if (person == null) {            // nessuna persona: forse una finestra di Tinder davanti alle carte
            AccessibilityNodeInfo close = findClose(root, 0);
            if (close != null && recoveries < 3) {
                recoveries++;
                stuckSig = sig;
                log("finestra di Tinder, la chiudo");
                click(close);
                later(this::step, between(600, 900));
                return;
            }
        }
        if (sig.equals(lastSig)) {
            if (!rechecked) {            // forse l'animazione non è finita: ricontrolla prima di agire
                rechecked = true;
                later(this::step, between(500, 800));
                return;
            }
            rechecked = false;
            if (++sameSig >= 3) {
                recover("il profilo non cambia");
                return;
            }
        } else {
            if (!sig.equals(stuckSig)) recoveries = 0;
            sameSig = 0;
            lastSig = sig;
            decided = false;
            rechecked = false;
        }
        retrying = false;
        // Stessa persona dopo uno scarto: non la rianalizza, chiude il profilo e riprova.
        // Dopo un like invece si richiede sempre conferma (potrebbe essere un'omonima).
        if (decided && !lastRight) {
            retrying = true;
            if (sameSig == 1) saveDump();
            profileOpen = sameSig == 2;      // il profilo è già stato chiuso: Indietro solo come ultima prova
            later(() -> act(false), between(100, 400));
            return;
        }

        say("Guardo il profilo…  ·  " + counts());
        AccessibilityNodeInfo info = findInfo(root, getResources().getDisplayMetrics().heightPixels, 0);
        if (info != null) {
            click(info);
            profileOpen = true;
            later(() -> analyze(lines), between(rules.readMin, rules.readMax));
        } else {
            profileOpen = false;
            later(() -> analyze(lines), between(500, 1200));
        }
    }

    private void analyze(List<String> cardLines) {
        if (!running) return;
        AccessibilityNodeInfo root = tinderRoot();
        LinkedHashSet<String> merged = new LinkedHashSet<>(cardLines);
        String opened = null;
        if (root != null) {
            List<String> now = texts(root);
            opened = personOf(now);
            infoInProfile = findInfo(root, getResources().getDisplayMetrics().heightPixels, 0) != null;
            merged.addAll(now);
        }
        boolean doubt = person != null && opened != null && !person.equalsIgnoreCase(opened);
        List<String> lines = new ArrayList<>(merged);

        String hitLine = null, hitWord = null;
        outer:
        for (String kw : keywords) {
            for (String l : lines) {
                if (matches(l, kw)) { hitLine = l; hitWord = kw; break outer; }
            }
        }
        String job = guessJob(lines);
        String name = person != null ? person : lines.isEmpty() ? "" : lines.get(0);
        String who = doubt ? "⚠ Leggo sia " + person + " sia " + opened + ", controlla.\n"
                : person != null ? person + "\n" : "";

        if (hitLine != null) {
            ask(who + "❤ «" + hitWord + "»: " + shorten(hitLine) + "\nMetto like?");
        } else if (job == null && rules.askIfNoJob) {
            ask("Lavoro non trovato (" + shorten(name) + "). Like o no?");
        } else {
            say("Lavoro: " + (job == null ? "—" : shorten(job)) + " → sinistra");
            closeThenSwipe(false);
        }
    }

    private void ask(String msg) {
        try { diagnose(); } catch (Throwable ignored) { }   // salva da sola cosa vedeva, da mandare a Claude
        awaiting = true;
        say(msg);
        setDecisionVisible(true);
        buzz();
        if ("1".equals(Store.setting(this, "askSound", "1"))) Sound.play(this);
    }

    private void decide(boolean like) {
        if (!running || !awaiting) return;
        awaiting = false;
        setDecisionVisible(false);
        say(like ? "Like ❤" : "Sinistra");
        later(() -> closeThenSwipe(like), 0);
    }

    private void closeThenSwipe(boolean right) {
        later(() -> act(right), between(100, 400));
    }

    /** Prima richiude sempre il profilo (torna la foto principale), poi scarta o mette like. */
    private void act(boolean right) {
        if (!running) return;
        if (profileOpen && !infoInProfile) {
            // Se nel frattempo Vale ha già richiuso il profilo, "Indietro" farebbe uscire da Tinder.
            AccessibilityNodeInfo r = tinderRoot();
            if (r != null && findInfo(r, getResources().getDisplayMetrics().heightPixels, 0) != null) profileOpen = false;
        }
        if (profileOpen) {
            profileOpen = false;
            performGlobalAction(GLOBAL_ACTION_BACK);
            later(() -> act(right), between(450, 800));
            return;
        }
        AccessibilityNodeInfo root = tinderRoot();
        // Ultimo controllo: davanti c'è ancora la persona analizzata? Se no, niente like né scarto.
        String front = root == null ? null : personOf(texts(root));
        if (person != null && front != null && !person.equalsIgnoreCase(front) && (right || mismatches < 2)) {
            mismatches++;
            saveDump();
            lastSig = "";
            decided = retrying = false;
            say("Davanti c'è " + front + ", non " + person + ": rileggo");
            later(this::step, between(400, 700));
            return;
        }
        mismatches = 0;
        AccessibilityNodeInfo btn = root == null || retrying ? null
                : findButton(root, right, getResources().getDisplayMetrics().heightPixels, 0);
        if (btn != null) {
            click(btn);
            done(right);
        } else {
            swipe(right);
        }
    }

    private void done(boolean right) {
        errors = 0;
        decided = true;
        lastRight = right;
        if (!retrying) { if (right) liked++; else left++; }
        afterSwipe();
    }

    private AccessibilityNodeInfo findButton(AccessibilityNodeInfo n, boolean right, int screenH, int depth) {
        if (n == null || depth > 60) return null;
        String id = n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName().toLowerCase(Locale.ROOT);
        id = id.substring(id.lastIndexOf('/') + 1);
        String d = n.getContentDescription() == null ? "" : n.getContentDescription().toString().toLowerCase(Locale.ROOT).trim();
        String t = n.getText() == null ? "" : n.getText().toString().toLowerCase(Locale.ROOT).trim();
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        // Solo nomi esatti: mai "Super Like" o la scheda "Likes".
        String[] names = right ? rules.likeNames : rules.nopeNames;
        String[] ids = right ? rules.likeIds : rules.nopeIds;
        if (n.isVisibleToUser() && r.centerY() > screenH * 0.55
                && (equalsAny(d, names) || equalsAny(t, names) || equalsAny(id, ids))) return n;
        for (AccessibilityNodeInfo c : front(n)) {
            AccessibilityNodeInfo f = findButton(c, right, screenH, depth + 1);
            if (f != null) return f;
        }
        return null;
    }

    private static boolean equalsAny(String s, String[] words) {
        for (String w : words) if (!w.isEmpty() && s.equals(w)) return true;
        return false;
    }

    private void afterSwipe() {
        if (retrying) {                  // tentativo ripetuto: non conta come nuovo profilo
            retrying = false;
            later(this::step, between(rules.stepMin, rules.stepMax));
            return;
        }
        seen++;
        saveStats("in corso");
        if (seen >= sessionMax) {
            stopRun("raggiunto il limite che hai scelto, ▶ per continuare");
            return;
        }
        long wait = between(rules.stepMin, rules.stepMax);
        if (rnd.nextDouble() < rules.distractProb) wait += between(rules.distractMin, rules.distractMax);
        if (seen >= nextBreakAt) {
            wait += between(rules.breakMinMs, rules.breakMaxMs);
            nextBreakAt = seen + nextBreakGap();
            say("Pausa di " + (wait / 60000 + 1) + " min…  ·  " + counts());
        } else {
            say(counts());
        }
        later(this::step, wait);
    }

    /** Limite scelto da Vale nelle impostazioni; 0 = nessun limite. */
    private int nextStop() {
        int limit = 0;
        try { limit = Integer.parseInt(Store.setting(this, "stopAfter", "0").trim()); } catch (Exception ignored) { }
        return limit > 0 ? seen + limit : Integer.MAX_VALUE;
    }

    private int nextBreakGap() {
        return rules.breakEveryMin + rnd.nextInt(Math.max(1, rules.breakEveryMax - rules.breakEveryMin + 1));
    }

    // ------------------------------------------------------------------ gesti

    private void swipe(boolean right) {
        if (!running) return;
        if (tinderRoot() == null) {      // mai swipare fuori da Tinder
            later(this::step, between(800, 1500));
            return;
        }
        DisplayMetrics dm = getResources().getDisplayMetrics();
        float w = dm.widthPixels, hgt = dm.heightPixels;

        // Android rifiuta gesti fuori dallo schermo: tutti i punti restano dentro.
        // Corsa lunga (almeno mezzo schermo): se è corta Tinder riporta la carta al centro.
        float sx = right ? w * frac(0.18, 0.36) : w * frac(0.64, 0.82);
        float sy = hgt * frac(0.42, 0.62);
        // Il gesto non deve mai partire sopra la nostra barra, ovunque sia stata trascinata.
        Rect bar = panelRect();
        if (bar != null && sy > bar.top - hgt * 0.03f && sy < bar.bottom + hgt * 0.03f)
            sy = bar.top > hgt * 0.42f ? bar.top - hgt * 0.06f : bar.bottom + hgt * 0.06f;
        float ex = right ? w * frac(0.90, 0.98) : w * frac(0.02, 0.10);
        float ey = clamp(sy + hgt * frac(-0.14, 0.14), hgt * 0.2f, hgt * 0.85f);
        float cx = clamp((sx + ex) / 2 + w * frac(-0.08, 0.08), 1, w - 1);
        float cy = clamp(Math.min(sy, ey) + hgt * frac(-0.10, 0.06), hgt * 0.15f, hgt * 0.85f);

        Path p = new Path();
        p.moveTo(sx, sy);
        p.quadTo(cx, cy, ex, ey);
        GestureDescription g = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, between(rules.swipeMsMin, rules.swipeMsMax)))
                .build();
        final int g0 = gen;
        dueAt = android.os.SystemClock.uptimeMillis() + 1000;
        boolean ok = dispatchGesture(g, new GestureResultCallback() {
            @Override public void onCompleted(GestureDescription d) { if (g0 != gen) return; cancels = 0; done(right); }
            @Override public void onCancelled(GestureDescription d) {
                // Di solito è Vale che sta toccando lo schermo: aspetta e riprende.
                if (g0 != gen || !running) return;
                log("swipe interrotto");
                if (++cancels >= 10) { cancels = 0; recover("swipe interrotto più volte"); return; }
                forget();
                later(SwipeService.this::step, between(1000, 1500));
            }
        }, null);
        if (!ok) recover("Android rifiuta lo swipe");
    }

    private void click(AccessibilityNodeInfo n) {
        AccessibilityNodeInfo c = n;
        while (c != null && !c.isClickable()) c = c.getParent();
        if (c != null && c.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        Rect bar = panelRect();
        if (bar != null && bar.contains(r.centerX(), r.centerY())) {   // la barra copre il pulsante: si sposta in alto
            panelLp.y = dp(30);
            wm.updateViewLayout(panel, panelLp);
            return;
        }
        Path p = new Path();
        p.moveTo(Math.max(1, r.exactCenterX() + frac(-6, 6)), Math.max(1, r.exactCenterY() + frac(-6, 6)));
        dispatchGesture(new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(p, 0, between(40, 120)))
                .build(), null, null);
    }

    // ------------------------------------------------------------------ lettura schermo

    /** Finestra di Tinder anche quando quella "attiva" è la nostra barra. */
    private AccessibilityNodeInfo tinderRoot() {
        AccessibilityNodeInfo a = getRootInActiveWindow();
        if (isTinder(a)) return a;
        for (AccessibilityWindowInfo win : getWindows()) {
            AccessibilityNodeInfo r = win.getRoot();
            if (isTinder(r)) return r;
        }
        return null;
    }

    private static boolean isTinder(AccessibilityNodeInfo root) {
        return root != null && root.getPackageName() != null && TINDER.contentEquals(root.getPackageName());
    }

    private static List<String> texts(AccessibilityNodeInfo root) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        collect(root, out, 0);
        return new ArrayList<>(out);
    }

    /**
     * Figli di un nodo senza le carte coperte: Tinder tiene già pronta la persona successiva
     * sotto quella visibile. Tra pannelli sovrapposti che mostrano una persona resta solo quello davanti.
     */
    private static List<AccessibilityNodeInfo> front(AccessibilityNodeInfo n) {
        DisplayMetrics dm = android.content.res.Resources.getSystem().getDisplayMetrics();
        List<AccessibilityNodeInfo> kids = new ArrayList<>();
        List<AccessibilityNodeInfo> big = new ArrayList<>();
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo c = n.getChild(i);
            if (c == null) continue;
            Rect r = new Rect();
            c.getBoundsInScreen(r);
            if (!r.isEmpty() && (r.right <= 0 || r.left >= dm.widthPixels)) continue;   // carta già volata via
            kids.add(c);
            if (r.width() > dm.widthPixels * 0.5 && r.height() > dm.heightPixels * 0.3) big.add(c);
        }
        if (big.size() < 2) return kids;
        AccessibilityNodeInfo top = null;
        List<AccessibilityNodeInfo> people = new ArrayList<>();
        for (AccessibilityNodeInfo c : big) {
            LinkedHashSet<String> t = new LinkedHashSet<>();
            collectAll(c, t, 0);
            if (personOf(new ArrayList<>(t)) == null) continue;
            people.add(c);
            if (top == null || c.getDrawingOrder() >= top.getDrawingOrder()) top = c;
        }
        if (people.size() < 2) return kids;
        Rect tr = new Rect();
        top.getBoundsInScreen(tr);
        for (AccessibilityNodeInfo c : people) {
            Rect r = new Rect(), x = new Rect();
            c.getBoundsInScreen(r);
            if (c != top && x.setIntersect(r, tr)
                    && (long) x.width() * x.height() * 2 > (long) r.width() * r.height()) removeSame(kids, c);
        }
        return kids;
    }

    private static void removeSame(List<AccessibilityNodeInfo> l, AccessibilityNodeInfo c) {
        for (int i = 0; i < l.size(); i++) if (l.get(i) == c) { l.remove(i); return; }
    }

    private static void collectAll(AccessibilityNodeInfo n, Set<String> out, int depth) {
        if (n == null || depth > 60) return;
        if (n.getText() != null) add(out, n.getText().toString());
        if (n.getContentDescription() != null) add(out, n.getContentDescription().toString());
        for (int i = 0; i < n.getChildCount(); i++) collectAll(n.getChild(i), out, depth + 1);
    }

    private static void collect(AccessibilityNodeInfo n, Set<String> out, int depth) {
        if (n == null || depth > 60) return;
        if (n.getText() != null) add(out, n.getText().toString());
        if (n.getContentDescription() != null) add(out, n.getContentDescription().toString());
        for (AccessibilityNodeInfo c : front(n)) collect(c, out, depth + 1);
    }

    private static void add(Set<String> out, String s) {
        String t = s.trim();
        if (!t.isEmpty() && t.length() < 600) out.add(t);
    }

    private AccessibilityNodeInfo findInfo(AccessibilityNodeInfo n, int screenH, int depth) {
        if (n == null || depth > 60) return null;
        String id = n.getViewIdResourceName() == null ? "" : n.getViewIdResourceName().toLowerCase(Locale.ROOT);
        String d = n.getContentDescription() == null ? "" : n.getContentDescription().toString().toLowerCase(Locale.ROOT);
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        // Esclude barra in alto e barra in basso (dove c'è il TUO profilo).
        boolean mid = r.centerY() > screenH * 0.15 && r.centerY() < screenH * 0.88;
        if (mid && (containsAny(id, rules.infoIdHints) || containsAny(d, rules.infoHints))) return n;
        for (AccessibilityNodeInfo c : front(n)) {
            AccessibilityNodeInfo f = findInfo(c, screenH, depth + 1);
            if (f != null) return f;
        }
        return null;
    }

    private String guessJob(List<String> lines) {
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i).toLowerCase(Locale.ROOT).replace(":", "").trim();
            for (String lab : rules.jobLabels) {
                if (l.equals(lab) && i + 1 < lines.size()) return lines.get(i + 1);
                if (l.startsWith(lab + " ") && l.length() > lab.length() + 2) return lines.get(i);
            }
        }
        for (String l : lines) {
            if (l.length() <= rules.jobLineMaxLen && !l.matches(".*[.!?].*") && rules.jobLine.matcher(l).find()) return l;
        }
        return null;
    }

    /** Parole corte (es. "IT") solo come parola intera e con le maiuscole; le altre ovunque. */
    private static boolean matches(String line, String kw) {
        if (kw.length() <= 3) {
            return Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(kw) + "(?![\\p{L}\\p{N}])")
                    .matcher(line).find();
        }
        return line.toLowerCase(Locale.ROOT).contains(kw.toLowerCase(Locale.ROOT));
    }

    private static boolean containsAny(String s, String[] words) {
        for (String w : words) if (!w.isEmpty() && s.contains(w)) return true;
        return false;
    }

    private static String signature(List<String> lines) {
        String p = personOf(lines);
        if (p != null) return p;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) b.append(lines.get(i)).append('|');
        return b.toString();
    }

    private static String personOf(List<String> lines) {
        // Nome + età identificano la persona, qualunque foto sia mostrata.
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i);
            if (NAME_AGE.matcher(l).matches()) return l.replaceAll("^(.*?),?\\s+(\\d{2})(,.*)?$", "$1 $2");
            if (i > 0 && AGE.matcher(l).matches() && NAME.matcher(lines.get(i - 1)).matches())
                return lines.get(i - 1).replaceAll(",$", "") + " " + l.replaceAll("\\D", "");
        }
        return null;
    }

    /** Diagnosi: elenca cosa vede il servizio, per tarare rules.json su Tinder vero. */
    private void diagnose() {
        saveDump();
        say("Diagnosi salvata: apri Filtro Tinder → Copia diagnosi");
    }

    private void saveDump() {
        AccessibilityNodeInfo root = tinderRoot();
        if (root == null) root = getRootInActiveWindow();
        StringBuilder b = new StringBuilder();
        b.append("app v").append(Store.NATIVE_VERSION).append(", ultimi eventi:\n").append(String.join("\n", events)).append('\n');
        b.append("stato: ").append(status == null ? "" : status.getText()).append('\n');
        if (root == null) b.append("Nessuna finestra leggibile.");
        else {
            b.append("pkg=").append(root.getPackageName()).append('\n');
            dumpNode(root, b, 0);
        }
        String d = b.length() > 15000 ? b.substring(0, 15000) + "\n…(tagliato)" : b.toString();
        Store.put(this, Store.DUMP, d);
    }

    private static void dumpNode(AccessibilityNodeInfo n, StringBuilder b, int depth) {
        if (n == null || depth > 40) return;
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        String cls = n.getClassName() == null ? "?" : n.getClassName().toString();
        cls = cls.substring(cls.lastIndexOf('.') + 1);
        for (int i = 0; i < Math.min(depth, 12); i++) b.append("  ");
        b.append(cls)
                .append(n.getViewIdResourceName() != null ? " #" + n.getViewIdResourceName() : "")
                .append(n.getText() != null ? " t=\"" + n.getText() + "\"" : "")
                .append(n.getContentDescription() != null ? " d=\"" + n.getContentDescription() + "\"" : "")
                .append(n.isClickable() ? " [click]" : "")
                .append(" z").append(n.getDrawingOrder()).append(' ').append(r.toShortString()).append('\n');
        for (int i = 0; i < n.getChildCount(); i++) dumpNode(n.getChild(i), b, depth + 1);
    }

    private void saveStats(String state) {
        try {
            JSONObject o = new JSONObject();
            o.put("seen", seen).put("liked", liked).put("left", left)
                    .put("state", state).put("ts", System.currentTimeMillis());
            Store.put(this, Store.STATS, o.toString());
        } catch (Exception ignored) { }
    }

    // ------------------------------------------------------------------ barra sovrapposta

    private void showPanel() {
        if (panel != null) return;
        int pad = dp(8);
        panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(pad * 2, pad, pad * 2, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.argb(238, 38, 30, 34));
        bg.setCornerRadius(dp(18));
        panel.setBackground(bg);

        View grip = new View(this);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.argb(150, 255, 255, 255));
        gd.setCornerRadius(dp(3));
        grip.setBackground(gd);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(44), dp(5));
        glp.gravity = Gravity.CENTER_HORIZONTAL;
        glp.setMargins(0, dp(2), 0, dp(8));
        panel.addView(grip, glp);

        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setTextSize(14);
        panel.addView(status);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);

        bLike = smallButton("❤ Like", Color.rgb(232, 76, 110));
        bLike.setOnClickListener(v -> decide(true));
        bNo = smallButton("✗ No", Color.rgb(110, 110, 120));
        bNo.setOnClickListener(v -> decide(false));
        bPause = smallButton("⏸", Color.rgb(70, 62, 68));
        bPause.setOnClickListener(v -> { if (running) stopRun("in pausa"); else resume(); });
        Button bDiag = smallButton("🔍", Color.rgb(70, 62, 68));
        bDiag.setOnClickListener(v -> diagnose());
        Button bClose = smallButton("✕", Color.rgb(70, 62, 68));
        bClose.setOnClickListener(v -> { stopRun("chiuso"); hidePanel(); });

        row.addView(bLike);
        row.addView(bNo);
        row.addView(bPause);
        row.addView(bDiag);
        row.addView(bClose);
        panel.addView(row);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP;
        int y = dp(30);
        try { y = Integer.parseInt(Store.setting(this, "barY", "" + y)); } catch (Exception ignored) { }
        lp.y = Math.max(0, Math.min(y, getResources().getDisplayMetrics().heightPixels - dp(130)));
        panelLp = lp;
        dragging = false;
        panel.setOnTouchListener(new DragBar());
        lp.horizontalMargin = 0.03f;
        wm.addView(panel, lp);
    }

    /** Trascina la barra in su e in giù (i pulsanti restano cliccabili); la posizione viene ricordata. */
    private class DragBar implements View.OnTouchListener {
        private float downY;
        private int startY;

        @Override public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    dragging = true;
                    downY = e.getRawY();
                    startY = panelLp.y;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int max = getResources().getDisplayMetrics().heightPixels - v.getHeight();
                    panelLp.y = Math.max(0, Math.min(startY + Math.round(e.getRawY() - downY), Math.max(0, max)));
                    if (panel != null) wm.updateViewLayout(panel, panelLp);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    Store.setSetting(SwipeService.this, "barY", "" + panelLp.y);
                    return true;
                default:
                    return true;
            }
        }
    }

    private Rect panelRect() {
        if (panel == null || panel.getHeight() == 0) return null;
        int[] p = new int[2];
        panel.getLocationOnScreen(p);
        return new Rect(p[0], p[1], p[0] + panel.getWidth(), p[1] + panel.getHeight());
    }

    private void hidePanel() {
        dragging = false;
        if (panel != null && wm != null) {
            try { wm.removeView(panel); } catch (Exception ignored) { }
        }
        panel = null;
    }

    private Button smallButton(String text, int color) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(14);
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(14));
        b.setBackground(d);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40));
        lp.setMargins(0, dp(6), dp(8), 0);
        b.setLayoutParams(lp);
        b.setPadding(dp(12), 0, dp(12), 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        return b;
    }

    private void setDecisionVisible(boolean v) {
        if (bLike == null) return;
        bLike.setVisibility(v ? View.VISIBLE : View.GONE);
        bNo.setVisibility(v ? View.VISIBLE : View.GONE);
    }

    private void buzz() {
        Vibrator v = getSystemService(Vibrator.class);
        if (v != null) v.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE));
    }

    private void say(String s) { if (status != null) status.setText(s); }

    private String counts() { return "visti " + seen + " · like " + liked + " · sinistra " + left; }

    // ------------------------------------------------------------------ utilità

    /** Ogni passo è protetto: un errore ferma il giro e lo mostra, senza far chiudere l'app. */
    private void later(Runnable r, long ms) {
        dueAt = android.os.SystemClock.uptimeMillis() + ms;
        h.postDelayed(() -> {
            if (dragging) { later(r, 300); return; }     // fermo mentre Vale sposta la barra
            try { r.run(); }
            catch (Throwable t) {
                log("errore: " + android.util.Log.getStackTraceString(t));
                if (++errors >= 4 || !running) {
                    Store.put(this, Store.DUMP, String.join("\n", events));
                    stopRun("errore (" + t.getClass().getSimpleName() + "): manda la diagnosi a Claude");
                } else {
                    awaiting = false;
                    setDecisionVisible(false);
                    forget();
                    later(this::step, 1000);
                }
            }
        }, ms);
    }

    private static float clamp(float v, float lo, float hi) { return Math.max(lo, Math.min(hi, v)); }

    private long between(long a, long b) { return a + (long) (rnd.nextDouble() * Math.max(0, b - a)); }

    private float frac(double a, double b) { return (float) (a + rnd.nextDouble() * (b - a)); }

    private static String shorten(String s) {
        String t = s.replace('\n', ' ');
        return t.length() > 90 ? t.substring(0, 90) + "…" : t;
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
