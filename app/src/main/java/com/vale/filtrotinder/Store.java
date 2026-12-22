package com.vale.filtrotinder;

import android.content.Context;
import android.content.SharedPreferences;

/** Tutto ciò che resta solo sul telefono: parole chiave, regole scaricate, diagnosi, statistiche. */
final class Store {
    /** Indirizzo della parte web (GitHub Pages). Cambiarlo richiede una nuova APK. */
    static final String BASE_URL = "https://jeannevale.github.io/filtro/";
    static final int NATIVE_VERSION = 10;

    private Store() {}

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("filtro", Context.MODE_PRIVATE);
    }

    static String get(Context c, String k) { return sp(c).getString(k, ""); }

    static void put(Context c, String k, String v) { sp(c).edit().putString(k, v).apply(); }

    /** Impostazioni scelte nella pagina web (prefisso a parte, per non toccare le altre chiavi). */
    static String setting(Context c, String k, String def) { return sp(c).getString("set_" + k, def); }

    static void setSetting(Context c, String k, String v) { put(c, "set_" + k, v); }

    // Chiavi usate
    static final String KEYWORDS = "keywords";   // JSON {categoria: [parole]} — scritto dalla parte web
    static final String RULES = "rules";         // ultima copia di rules.json
    static final String DUMP = "dump";           // ultima diagnosi
    static final String STATS = "stats";         // JSON dell'ultima sessione
}
