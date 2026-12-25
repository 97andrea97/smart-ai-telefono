package app.smartai.telefono;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Locale;

/**
 * Esporta i dati (25/12/2026): un file JSON da portare sul PC (pagina pc_visualizza/visualizza_dati_v.html).
 * Solo campi di un elenco ammesso, scritto qui sotto: niente "tutto meno i segreti". Chiave Gemini, chiave
 * dell'orologio, gettone, gesto e impronta non entrano mai: non si leggono nemmeno (niente Cassaforte).
 * costruisci() e' pura (nessun accesso alle preferenze): la controlla pc_visualizza/prova_esporta.mjs.
 */
final class Esporta {
    private Esporta() { }

    static final String[] CAMPI_VOCE = {"testo", "tipo", "scadenza", "ora", "fatta"};
    static final String[] CAMPI_IMPOSTAZIONI = {"modello", "ricerca_google", "calendario"};
    private static final int MAX_RIGA = 200, MAX_RIGHE = 40, MAX_VOCI = 300;

    /** Il file, da: voci della lista, nome del modello, ricerca, nome del calendario, righe del registro, data di oggi. */
    static String costruisci(JSONArray voci, String modello, boolean ricerca, String calendario, String[] registro, String quando) throws Exception {
        JSONObject r = new JSONObject();
        r.put("formato", "smart-ai-v-dati");
        r.put("versione", 1);
        r.put("esportato", quando == null ? "" : quando);
        JSONArray lista = new JSONArray();
        for (int k = 0; voci != null && k < voci.length() && k < MAX_VOCI; k++) {
            JSONObject v = voci.optJSONObject(k);
            if (v == null) continue;
            JSONObject o = new JSONObject();
            for (String c : CAMPI_VOCE) o.put(c, v.has(c) ? v.get(c) : JSONObject.NULL);
            lista.put(o);
        }
        r.put("lista", lista);
        JSONObject i = new JSONObject();
        i.put("modello", modello == null ? "" : modello);
        i.put("ricerca_google", ricerca);
        i.put("calendario", calendario == null ? "" : calendario);
        r.put("impostazioni", i);
        JSONArray reg = new JSONArray();
        for (int k = 0; registro != null && k < registro.length && k < MAX_RIGHE; k++) {
            String s = registro[k] == null ? "" : registro[k];
            reg.put(s.length() > MAX_RIGA ? s.substring(0, MAX_RIGA) : s);
        }
        r.put("registro", reg);
        return r.toString(2);
    }

    /** Legge lista, modello, ricerca, calendario scelto e registro del telefono e costruisce il file. */
    static String perOra(Context c) throws Exception {
        String nome = "tutti";
        if (Calendario.permesso(c)) {
            long s = Servizio.preferenze(c).getLong(Calendario.SCELTO, -1);
            JSONArray cal = Calendario.calendari(c);
            for (int k = 0; k < cal.length(); k++) {
                JSONObject o = cal.optJSONObject(k);
                if (o != null && o.optLong("id") == s) nome = o.optString("nome");
            }
        }
        String[] reg = Servizio.registro().split("\n");
        String oggi = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ITALY).format(new java.util.Date());
        return costruisci(Lista.tutte(c), Servizio.preferenze(c).getString(Gemini.MODELLO, Gemini.MODELLO_DI_SERIE),
                Servizio.preferenze(c).getBoolean(Gemini.CERCA, false), nome, reg, oggi);
    }
}
