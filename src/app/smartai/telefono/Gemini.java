package app.smartai.telefono;

import android.content.Context;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Il cervello della V nel telefono (25/12/2026): una chiamata a Gemini (generateContent) con l'audio dell'orologio, che
 * trascrive e risponde insieme. La lista e l'agenda passano per la chiamata di funzioni; la ricerca Google e' facoltativa
 * (impostazioni). La chiave va nell'intestazione x-goog-api-key e non si scrive mai nel registro.
 * Il nome del modello si sceglie nelle impostazioni: quello di serie e' una scelta prudente, da controllare sulla pagina
 * ufficiale dei modelli di Google.
 */
final class Gemini {
    private Gemini() { }

    static final String MODELLO = "motore_modello";
    static final String CERCA = "motore_cerca";
    static final String MODELLO_DI_SERIE = "gemini-flash-latest";
    private static final String INDIRIZZO = "https://generativelanguage.googleapis.com/v1beta/models/";
    private static final int GIRI = 5;

    static final class Esito {
        final String testo, risposta;
        Esito(String testo, String risposta) { this.testo = testo; this.risposta = risposta; }
    }

    private static String istruzioni() {
        String oggi = new SimpleDateFormat("EEEE yyyy-MM-dd HH:mm", Locale.ITALIAN).format(new Date());
        return "Sei l'assistente vocale di un orologio da polso. Adesso e' " + oggi + ". L'utente ti parla in italiano.\n"
                + "1. Trascrivi fedelmente l'audio.\n"
                + "2. Se chiede di aggiungere qualcosa alla lista o alla spesa, di ricordargli qualcosa in un giorno o a un'ora, "
                + "di segnare una cosa fatta, di toglierla, o cosa deve fare o comprare, usa le funzioni. Giorni nel formato "
                + "aaaa-mm-gg, ore hh:mm; \"domani\", \"lunedi'\" e simili calcolali da oggi. Per gli impegni del calendario usa agenda.\n"
                + "3. Per ogni altra domanda rispondi tu.\n"
                + "La risposta si ascolta dall'altoparlante: al massimo due frasi brevi in italiano parlato, niente elenchi, "
                + "niente markdown, niente domande di seguito ne' proposte. Cerca sul web solo per fatti che cambiano e cita "
                + "solo il nome della fonte.\n"
                + "Scrivi sempre e solo due righe:\nTRASCRITTO: <la trascrizione>\nRISPOSTA: <la risposta>";
    }

    private static JSONObject parametro(String tipo, String descrizione) throws Exception {
        return new JSONObject().put("type", tipo).put("description", descrizione);
    }

    private static JSONObject funzione(String nome, String descrizione, JSONObject proprieta, String... richiesti) throws Exception {
        JSONObject p = new JSONObject().put("type", "object").put("properties", proprieta);
        if (richiesti.length > 0) p.put("required", new JSONArray(java.util.Arrays.asList(richiesti)));
        return new JSONObject().put("name", nome).put("description", descrizione).put("parameters", p);
    }

    private static JSONArray funzioni() throws Exception {
        JSONArray f = new JSONArray();
        f.put(funzione("aggiungi", "Aggiunge una voce alla lista (spesa o cosa da fare), con giorno e ora facoltativi.",
                new JSONObject()
                        .put("testo", parametro("string", "La voce, breve"))
                        .put("tipo", parametro("string", "spesa oppure cosa").put("enum", new JSONArray().put("spesa").put("cosa")))
                        .put("giorno", parametro("string", "aaaa-mm-gg, facoltativo"))
                        .put("ora", parametro("string", "hh:mm, facoltativa")), "testo", "tipo"));
        f.put(funzione("fatto", "Segna fatta la voce aperta che contiene il testo.",
                new JSONObject().put("testo", parametro("string", "Parte del testo della voce")), "testo"));
        f.put(funzione("togli", "Toglie dalla lista la voce aperta che contiene il testo.",
                new JSONObject().put("testo", parametro("string", "Parte del testo della voce")), "testo"));
        f.put(funzione("leggi", "Elenca le voci aperte della lista.",
                new JSONObject()
                        .put("tipo", parametro("string", "spesa, cosa, o vuoto per tutte"))
                        .put("giorno", parametro("string", "aaaa-mm-gg, o vuoto per tutti i giorni"))));
        f.put(funzione("agenda", "Gli eventi del calendario del telefono in un giorno.",
                new JSONObject().put("giorno", parametro("string", "aaaa-mm-gg, vuoto per oggi"))));
        return f;
    }

    private static JSONObject esegui(Context c, String nome, JSONObject a) throws Exception {
        if ("aggiungi".equals(nome)) return Lista.aggiungi(c, a.optString("testo"), a.optString("tipo"), a.optString("giorno"), a.optString("ora"));
        if ("fatto".equals(nome)) return Lista.chiudi(c, a.optString("testo"), true);
        if ("togli".equals(nome)) return Lista.chiudi(c, a.optString("testo"), false);
        if ("leggi".equals(nome)) return new JSONObject().put("voci", Lista.leggi(c, a.optString("tipo"), a.optString("giorno")));
        if ("agenda".equals(nome)) {
            if (!Calendario.permesso(c)) return new JSONObject().put("ok", false).put("nota", "calendario non consentito");
            return new JSONObject().put("eventi", Calendario.giorno(c, a.optString("giorno")));
        }
        return new JSONObject().put("ok", false).put("nota", "funzione sconosciuta");
    }

    /** wav = file WAV PCM 16 bit mono. Lancia un errore con un messaggio corto da mostrare all'orologio. */
    static Esito chiedi(Context c, byte[] wav) throws Exception {
        String chiave = Cassaforte.leggi(c, Cassaforte.GEMINI);
        if (chiave == null) throw new Exception("Manca la chiave Gemini nell'app");
        String modello = Servizio.preferenze(c).getString(MODELLO, MODELLO_DI_SERIE).trim();
        if (!modello.matches("[A-Za-z0-9._-]{1,80}")) throw new Exception("Nome del modello non valido");
        boolean cerca = Servizio.preferenze(c).getBoolean(CERCA, false);

        JSONArray contenuti = new JSONArray();
        JSONArray parti = new JSONArray();
        parti.put(new JSONObject().put("inlineData", new JSONObject().put("mimeType", "audio/wav").put("data", Base64.encodeToString(wav, Base64.NO_WRAP))));
        contenuti.put(new JSONObject().put("role", "user").put("parts", parti));

        for (int giro = 0; giro < GIRI; giro++) {
            JSONObject corpo = new JSONObject();
            corpo.put("systemInstruction", new JSONObject().put("parts", new JSONArray().put(new JSONObject().put("text", istruzioni()))));
            corpo.put("contents", contenuti);
            JSONArray strumenti = new JSONArray().put(new JSONObject().put("functionDeclarations", funzioni()));
            if (cerca) strumenti.put(new JSONObject().put("googleSearch", new JSONObject()));
            corpo.put("tools", strumenti);
            corpo.put("generationConfig", new JSONObject().put("temperature", 0.3));
            int[] stato = new int[1];
            String testo = posta(INDIRIZZO + modello + ":generateContent", chiave, corpo.toString(), stato);
            if (stato[0] == 400 && cerca) {
                // Se il modello non accetta la ricerca insieme alle funzioni, si riprova senza ricerca.
                Servizio.scrivi("motore: Gemini rifiuta ricerca e funzioni insieme, riprovo senza ricerca");
                cerca = false;
                giro--;
                continue;
            }
            if (stato[0] == 401 || stato[0] == 403) throw new Exception("Chiave Gemini rifiutata");
            if (stato[0] == 404) throw new Exception("Modello Gemini non trovato: cambialo nell'app");
            if (stato[0] == 429) throw new Exception("Gemini: limite di uso raggiunto");
            if (stato[0] != 200) throw new Exception("Gemini: errore " + stato[0]);
            JSONObject r = new JSONObject(testo);
            JSONArray cand = r.optJSONArray("candidates");
            JSONObject contenuto = cand == null || cand.length() == 0 ? null : cand.getJSONObject(0).optJSONObject("content");
            if (contenuto == null) throw new Exception("Gemini non ha risposto");
            JSONArray p = contenuto.optJSONArray("parts");
            if (p == null) p = new JSONArray();
            StringBuilder scritto = new StringBuilder();
            JSONArray risposte = new JSONArray();
            for (int k = 0; k < p.length(); k++) {
                JSONObject x = p.getJSONObject(k);
                JSONObject chiamata = x.optJSONObject("functionCall");
                if (chiamata != null) {
                    String nome = chiamata.optString("name");
                    JSONObject args = chiamata.optJSONObject("args");
                    JSONObject esito = esegui(c, nome, args == null ? new JSONObject() : args);
                    Servizio.scrivi("motore: funzione " + nome);
                    risposte.put(new JSONObject().put("functionResponse", new JSONObject().put("name", nome).put("response", esito)));
                } else if (x.has("text") && !x.optBoolean("thought")) scritto.append(x.optString("text"));
            }
            if (risposte.length() == 0) return leggiRighe(scritto.toString());
            contenuti.put(contenuto);
            contenuti.put(new JSONObject().put("role", "user").put("parts", risposte));
        }
        throw new Exception("Gemini: troppe funzioni di fila");
    }

    private static Esito leggiRighe(String s) {
        String testo = "", risposta = "";
        int t = s.indexOf("TRASCRITTO:"), r = s.indexOf("RISPOSTA:");
        if (t >= 0 && r > t) { testo = s.substring(t + 11, r).trim(); risposta = s.substring(r + 9).trim(); }
        else if (r >= 0) risposta = s.substring(r + 9).trim();
        else risposta = s.trim();
        return new Esito(testo, risposta);
    }

    private static String posta(String indirizzo, String chiave, String corpo, int[] stato) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(indirizzo).openConnection();
        try {
            c.setConnectTimeout(15000);
            c.setReadTimeout(60000);
            c.setUseCaches(false);
            c.setInstanceFollowRedirects(false);
            c.setRequestMethod("POST");
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            c.setRequestProperty("x-goog-api-key", chiave);
            byte[] b = corpo.getBytes(StandardCharsets.UTF_8);
            c.setFixedLengthStreamingMode(b.length);
            try (OutputStream o = c.getOutputStream()) { o.write(b); }
            stato[0] = c.getResponseCode();
            InputStream in = stato[0] < 400 ? c.getInputStream() : c.getErrorStream();
            if (in == null) return "";
            try {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    if (out.size() > 2 * 1024 * 1024) throw new java.io.IOException("risposta troppo grande");
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            } finally { in.close(); }
        } finally { c.disconnect(); }
    }
}
