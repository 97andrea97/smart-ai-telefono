package app.smartai.telefono;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.UUID;

/**
 * La lista della V nel telefono (25/12/2026, motore nel telefono): spesa e cose da fare, con giorno e ora facoltativi.
 * Sta nelle preferenze private dell'app, in JSON: [{ id, testo, tipo ("spesa" o "cosa"), scadenza ("aaaa-mm-gg" o null),
 * ora ("hh:mm" o null), fatta, tolta, aggiornato_il (ms) }]. La governa la voce (Gemini, chiamata di funzioni); Promemoria
 * legge da qui le sveglie quando il motore e' acceso. Sincronizzazione con la webapp (Sincronizza.java): una voce tolta resta
 * come segno "tolta" e vince l'ultima modifica, con la stessa regola di webapp_v/worker/fusione.js.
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
        salva(c, a);
        Sincronizza.dopoModifica(c);
    }

    private static void salva(Context c, JSONArray a) {
        Servizio.preferenze(c).edit().putString(CHIAVE, a.toString()).commit();
        Promemoria.aggiorna(c);
    }

    /** Le voci aperte, nella forma che Promemoria.daLista legge (id, testo, scadenza, ora). */
    static synchronized JSONArray aperte(Context c) {
        JSONArray a = tutte(c), r = new JSONArray();
        for (int k = 0; k < a.length(); k++) {
            JSONObject v = a.optJSONObject(k);
            if (v != null && !v.optBoolean("fatta") && !v.optBoolean("tolta")) r.put(v);
        }
        return r;
    }

    static synchronized JSONObject aggiungi(Context c, String testo, String tipo, String giorno, String ora) throws Exception {
        testo = testo == null ? "" : testo.trim();
        if (testo.isEmpty()) return esito(false, "testo vuoto");
        JSONArray a = tutte(c);
        int vive = 0;
        for (int k = 0; k < a.length(); k++) if (!a.getJSONObject(k).optBoolean("tolta")) vive++;
        if (vive >= MAX_VOCI) return esito(false, "lista piena");
        JSONObject v = new JSONObject();
        v.put("id", UUID.randomUUID().toString().replace("-", "").substring(0, 16));
        v.put("testo", testo.length() > 200 ? testo.substring(0, 200) : testo);
        v.put("tipo", "spesa".equals(tipo) ? "spesa" : "cosa");
        v.put("scadenza", giorno != null && giorno.matches("\\d{4}-\\d{2}-\\d{2}") ? giorno : JSONObject.NULL);
        v.put("ora", ora != null && ora.matches("\\d{2}:\\d{2}") ? ora : JSONObject.NULL);
        v.put("fatta", false);
        v.put("tolta", false);
        v.put("aggiornato_il", System.currentTimeMillis());
        a.put(v);
        scrivi(c, a);
        return esito(true, "aggiunta: " + v.getString("testo"));
    }

    /** fatto = true segna fatta, false la segna tolta (resta come segno per la sincronizzazione). Cerca la prima voce aperta che contiene il testo detto. */
    static synchronized JSONObject chiudi(Context c, String testo, boolean fatto) throws Exception {
        String cerca = testo == null ? "" : testo.trim().toLowerCase(Locale.ITALIAN);
        if (cerca.isEmpty()) return esito(false, "testo vuoto");
        JSONArray a = tutte(c), r = new JSONArray();
        String trovata = null;
        for (int k = 0; k < a.length(); k++) {
            JSONObject v = a.getJSONObject(k);
            String t = v.optString("testo").toLowerCase(Locale.ITALIAN);
            if (trovata == null && !v.optBoolean("fatta") && !v.optBoolean("tolta") && (t.contains(cerca) || cerca.contains(t))) {
                trovata = v.optString("testo");
                v.put(fatto ? "fatta" : "tolta", true);
                v.put("aggiornato_il", System.currentTimeMillis());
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

    /**
     * Fonde le voci arrivate dalla webapp (stessa regola di webapp_v/worker/fusione.js): vince aggiornato_il piu' grande,
     * a pari tempo la chiave piu' grande (tolta in testa). Non rimanda alla webapp: arrivano da li'.
     */
    static synchronized void fondi(Context c, JSONArray arrivate) throws Exception {
        JSONArray a = tutte(c);
        LinkedHashMap<String, JSONObject> m = new LinkedHashMap<>();
        for (int k = 0; k < a.length(); k++) { JSONObject v = a.optJSONObject(k); if (v != null) m.put(v.optString("id"), v); }
        boolean cambiato = false;
        long adesso = System.currentTimeMillis();
        for (int k = 0; arrivate != null && k < arrivate.length(); k++) {
            JSONObject v = valida(arrivate.optJSONObject(k), adesso);
            if (v == null) continue;
            JSONObject vecchia = m.get(v.getString("id"));
            if (vecchia == null || vince(vecchia, v)) { m.put(v.getString("id"), v); cambiato = true; }
        }
        if (!cambiato) return;
        JSONArray r = new JSONArray();
        for (JSONObject v : m.values()) r.put(v);
        salva(c, r);
    }

    private static JSONObject valida(JSONObject v, long adesso) throws Exception {
        if (v == null) return null;
        String id = v.optString("id"), testo = v.optString("testo").trim();
        if (!id.matches("[A-Za-z0-9_-]{1,40}") || testo.isEmpty()) return null;
        long t = Math.max(0, v.optLong("aggiornato_il", 0));
        if (t > adesso + 5 * 60 * 1000) t = adesso;
        String g = v.isNull("scadenza") ? "" : v.optString("scadenza"), o = v.isNull("ora") ? "" : v.optString("ora");
        JSONObject r = new JSONObject();
        r.put("id", id);
        r.put("testo", testo.length() > 200 ? testo.substring(0, 200) : testo);
        r.put("tipo", "spesa".equals(v.optString("tipo")) ? "spesa" : "cosa");
        r.put("scadenza", g.matches("\\d{4}-\\d{2}-\\d{2}") ? g : JSONObject.NULL);
        r.put("ora", o.matches("\\d{2}:\\d{2}") ? o : JSONObject.NULL);
        r.put("fatta", v.optBoolean("fatta"));
        r.put("tolta", v.optBoolean("tolta"));
        r.put("aggiornato_il", t);
        return r;
    }

    private static String chiave(JSONObject v) {
        return (v.optBoolean("tolta") ? "1" : "0") + "\n" + (v.optBoolean("fatta") ? "1" : "0") + "\n" + v.optString("testo") + "\n"
                + v.optString("tipo") + "\n" + (v.isNull("scadenza") ? "" : v.optString("scadenza")) + "\n"
                + (v.isNull("ora") ? "" : v.optString("ora"));
    }

    private static boolean vince(JSONObject vecchia, JSONObject nuova) {
        long a = vecchia.optLong("aggiornato_il", 0), b = nuova.optLong("aggiornato_il", 0);
        if (a != b) return b > a;
        return chiave(nuova).compareTo(chiave(vecchia)) > 0;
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
