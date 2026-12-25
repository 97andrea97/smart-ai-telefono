package app.smartai.telefono;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;
import java.util.UUID;

/**
 * La lista della V nel telefono (25/12/2026, motore nel telefono): spesa e cose da fare, con giorno e ora facoltativi.
 * Sta nelle preferenze private dell'app, in JSON: [{ id, testo, tipo ("spesa" o "cosa"), scadenza ("aaaa-mm-gg" o null),
 * ora ("hh:mm" o null), fatta }]. La governa la voce (Gemini, chiamata di funzioni); Promemoria legge da qui le sveglie
 * quando il motore e' acceso.
 */
final class Lista {
    private Lista() { }

    private static final String CHIAVE = "lista_v";
    private static final int MAX_VOCI = 300;

    static synchronized JSONArray tutte(Context c) {
        try { return new JSONArray(Servizio.preferenze(c).getString(CHIAVE, "[]")); }
        catch (Exception e) { return new JSONArray(); }
    }

    private static void scrivi(Context c, JSONArray a) {
        Servizio.preferenze(c).edit().putString(CHIAVE, a.toString()).commit();
        Promemoria.aggiorna(c);
    }

    /** Le voci aperte, nella forma che Promemoria.daLista legge (id, testo, scadenza, ora). */
    static synchronized JSONArray aperte(Context c) {
        JSONArray a = tutte(c), r = new JSONArray();
        for (int k = 0; k < a.length(); k++) {
            JSONObject v = a.optJSONObject(k);
            if (v != null && !v.optBoolean("fatta")) r.put(v);
        }
        return r;
    }

    static synchronized JSONObject aggiungi(Context c, String testo, String tipo, String giorno, String ora) throws Exception {
        testo = testo == null ? "" : testo.trim();
        if (testo.isEmpty()) return esito(false, "testo vuoto");
        JSONArray a = tutte(c);
        if (a.length() >= MAX_VOCI) return esito(false, "lista piena");
        JSONObject v = new JSONObject();
        v.put("id", UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        v.put("testo", testo.length() > 200 ? testo.substring(0, 200) : testo);
        v.put("tipo", "spesa".equals(tipo) ? "spesa" : "cosa");
        v.put("scadenza", giorno != null && giorno.matches("\\d{4}-\\d{2}-\\d{2}") ? giorno : JSONObject.NULL);
        v.put("ora", ora != null && ora.matches("\\d{2}:\\d{2}") ? ora : JSONObject.NULL);
        v.put("fatta", false);
        a.put(v);
        scrivi(c, a);
        return esito(true, "aggiunta: " + v.getString("testo"));
    }

    /** fatto = true segna fatta, false toglie del tutto. Cerca la prima voce aperta che contiene il testo detto. */
    static synchronized JSONObject chiudi(Context c, String testo, boolean fatto) throws Exception {
        String cerca = testo == null ? "" : testo.trim().toLowerCase(Locale.ITALIAN);
        if (cerca.isEmpty()) return esito(false, "testo vuoto");
        JSONArray a = tutte(c), r = new JSONArray();
        String trovata = null;
        for (int k = 0; k < a.length(); k++) {
            JSONObject v = a.getJSONObject(k);
            String t = v.optString("testo").toLowerCase(Locale.ITALIAN);
            if (trovata == null && !v.optBoolean("fatta") && (t.contains(cerca) || cerca.contains(t))) {
                trovata = v.optString("testo");
                if (fatto) { v.put("fatta", true); r.put(v); }
                continue;
            }
            r.put(v);
        }
        if (trovata == null) return esito(false, "non trovata: " + testo);
        scrivi(c, r);
        return esito(true, (fatto ? "fatta: " : "tolta: ") + trovata);
    }

    /** Voci aperte, filtrate per tipo ("spesa", "cosa" o vuoto) e giorno ("aaaa-mm-gg" o vuoto). */
    static synchronized JSONArray leggi(Context c, String tipo, String giorno) {
        JSONArray a = aperte(c), r = new JSONArray();
        for (int k = 0; k < a.length(); k++) {
            JSONObject v = a.optJSONObject(k);
            if (tipo != null && !tipo.isEmpty() && !tipo.equals(v.optString("tipo"))) continue;
            if (giorno != null && !giorno.isEmpty() && !giorno.equals(v.optString("scadenza"))) continue;
            r.put(v);
        }
        return r;
    }

    /** Una riga corta per lo schermo: "testo (gg/mm hh:mm)". */
    static String riga(JSONObject v) {
        String g = v.isNull("scadenza") ? "" : v.optString("scadenza");
        String o = v.isNull("ora") ? "" : v.optString("ora");
        String quando = g.length() == 10 ? g.substring(8, 10) + "/" + g.substring(5, 7) + (o.isEmpty() ? "" : " " + o) : "";
        return v.optString("testo") + (quando.isEmpty() ? "" : " (" + quando + ")");
    }

    private static JSONObject esito(boolean ok, String nota) throws Exception {
        JSONObject r = new JSONObject();
        r.put("ok", ok);
        r.put("nota", nota);
        return r;
    }
}
