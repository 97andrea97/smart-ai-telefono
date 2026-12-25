package app.smartai.telefono;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Sincronizzazione della lista con la webapp v-lista (25/12/2026, cartella webapp_v). Manda tutte le voci (anche le tolte)
 * a POST {indirizzo}/api/sinc col token del dispositivo (Cassaforte, mai nel registro) e fonde la risposta con la stessa
 * regola della webapp (Lista.fondi). Parte a ogni modifica della lista, all'apertura dell'app e dal tasto "Sincronizza ora".
 * Senza indirizzo, senza token o senza rete non fa niente: la lista resta quella del telefono.
 */
final class Sincronizza {
    private Sincronizza() { }

    static final String INDIRIZZO = "sinc_indirizzo";
    static final String ESITO = "sinc_esito";

    private static final ExecutorService CODA = Executors.newSingleThreadExecutor();
    private static final AtomicBoolean IN_CODA = new AtomicBoolean(false);

    static boolean pronta(Context c) {
        return !Servizio.preferenze(c).getString(INDIRIZZO, "").isEmpty() && Cassaforte.ha(c, Cassaforte.WEBAPP);
    }

    /** "https://..." senza la barra in fondo, o "" se non va bene. */
    static String pulisci(String s) {
        s = s == null ? "" : s.trim();
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s.matches("https://[A-Za-z0-9.-]+(:\\d+)?") ? s : "";
    }

    static void dopoModifica(Context c) { avvia(c); }

    /** In sottofondo; piu' richieste ravvicinate diventano una sola. */
    static void avvia(Context c) {
        final Context app = c.getApplicationContext();
        if (!pronta(app)) return;
        if (!IN_CODA.compareAndSet(false, true)) return;
        CODA.execute(new Runnable() { @Override public void run() {
            IN_CODA.set(false);
            ora(app);
        } });
    }

    /** Sincronizza subito (da un thread di sottofondo). Ritorna l'esito in italiano, da mostrare. */
    static String ora(Context c) {
        String esito;
        try { esito = esegui(c); }
        catch (java.io.IOException e) { esito = "Sincronizzazione non riuscita: rete assente o webapp irraggiungibile"; }
        catch (Exception e) { esito = "Sincronizzazione non riuscita (" + e.getClass().getSimpleName() + ")"; }
        Servizio.preferenze(c).edit().putString(ESITO, esito).apply();
        Servizio.scrivi("lista: " + esito);
        return esito;
    }

    private static String esegui(Context c) throws Exception {
        String indirizzo = Servizio.preferenze(c).getString(INDIRIZZO, "");
        String token = Cassaforte.leggi(c, Cassaforte.WEBAPP);
        if (indirizzo.isEmpty() || token == null) return "Sincronizzazione spenta: mancano indirizzo o token";
        byte[] corpo = new JSONObject().put("voci", Lista.tutte(c)).toString().getBytes(StandardCharsets.UTF_8);
        HttpURLConnection h = (HttpURLConnection) new URL(indirizzo + "/api/sinc").openConnection();
        try {
            h.setConnectTimeout(10000);
            h.setReadTimeout(20000);
            h.setDoOutput(true);
            h.setRequestMethod("POST");
            h.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            h.setRequestProperty("Authorization", "Bearer " + token);
            try (OutputStream o = h.getOutputStream()) { o.write(corpo); }
            int stato = h.getResponseCode();
            if (stato == 401) return "Sincronizzazione rifiutata: token non valido o revocato";
            if (stato != 200) return "Sincronizzazione non riuscita (risposta " + stato + ")";
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            try (InputStream in = h.getInputStream()) {
                byte[] buf = new byte[8192];
                for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
            }
            JSONArray voci = new JSONObject(new String(b.toByteArray(), StandardCharsets.UTF_8)).getJSONArray("voci");
            Lista.fondi(c, voci);
            java.text.SimpleDateFormat f = new java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.ITALIAN);
            return "Sincronizzata il " + f.format(new java.util.Date()) + " (" + Lista.aperte(c).length() + " voci aperte)";
        } finally { h.disconnect(); }
    }
}
