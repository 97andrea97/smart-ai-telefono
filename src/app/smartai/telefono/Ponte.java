package app.smartai.telefono;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

import org.json.JSONObject;

/**
 * Fa per l'orologio cio' che fa la sua wifi (main/rete.c): POST {base}/o/invia con la busta e, se l'orologio aspetta,
 * GET {base}/o/risposta?id= finche' arriva. Il telefono vede indirizzo e gettone, non il contenuto: la busta e'
 * cifrata con la chiave dell'orologio.
 *
 * Stati restituiti: quello HTTP del ponte; 0 = ponte non raggiunto (l'orologio rimanda dalla sua wifi);
 * 1 = errore dopo aver cominciato a mandare (niente ripiego, per non mandare due volte la stessa busta).
 */
final class Ponte {
    static final int NON_RAGGIUNTO = 0;
    static final int ERRORE_DOPO = 1;
    private static final int ATTESA_COLLEGAMENTO_MS = 8000;
    private static final int ATTESA_LETTURA_MS = 10000;
    private static final int MASSIMO_CORPO = 64 * 1024;

    static final class Esito {
        final int stato;
        final byte[] corpo;
        Esito(int stato, byte[] corpo) { this.stato = stato; this.corpo = corpo; }
    }

    private static final byte[] VUOTO = new byte[0];

    /** inizio = momento della conferma all'orologio: il ritiro finisce entro attesaMs da li'. */
    static Esito invia(String base, String gettone, byte[] busta, boolean attendi, long attesaMs, long inizio) {
        if (!base.startsWith("https://")) return new Esito(NON_RAGGIUNTO, VUOTO);
        String id;
        HttpURLConnection c;
        try {
            c = apri(base + "/o/invia", "POST", gettone);
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(busta.length);
            c.setRequestProperty("Content-Type", "application/octet-stream");
            c.connect();
        } catch (IOException e) {
            return new Esito(NON_RAGGIUNTO, VUOTO);
        }
        try {
            try (OutputStream o = c.getOutputStream()) { o.write(busta); }
            int st = c.getResponseCode();
            if (st != 200) { scarta(c); return new Esito(st, VUOTO); }
            String testo = new String(leggi(c), StandardCharsets.UTF_8);
            if (!attendi) return new Esito(200, VUOTO);
            id = new JSONObject(testo).getString("id");
        } catch (Exception e) {
            return new Esito(ERRORE_DOPO, VUOTO);
        }
        try {
            String url = base + "/o/risposta?id=" + URLEncoder.encode(id, "UTF-8");
            while (true) {
                HttpURLConnection r = apri(url, "GET", gettone);
                int st = r.getResponseCode();
                if (st == 200) return new Esito(200, leggi(r));
                scarta(r);
                if (st != 204) return new Esito(st, VUOTO);
                long t = System.currentTimeMillis() - inizio;
                if (t >= attesaMs) return new Esito(204, VUOTO);
                // Stessi passi dell'orologio (rete.c): 100 ms nel primo secondo, 250 fino a 5 s, poi 500.
                Thread.sleep(t < 1000 ? 100 : t < 5000 ? 250 : 500);
            }
        } catch (Exception e) {
            return new Esito(ERRORE_DOPO, VUOTO);
        }
    }

    private static HttpURLConnection apri(String url, String metodo, String gettone) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod(metodo);
        c.setConnectTimeout(ATTESA_COLLEGAMENTO_MS);
        c.setReadTimeout(ATTESA_LETTURA_MS);
        c.setUseCaches(false);
        c.setInstanceFollowRedirects(false);
        c.setRequestProperty("Authorization", "Bearer " + gettone);
        return c;
    }

    // Legge tutto e chiude il flusso: la connessione resta aperta per la richiesta dopo.
    private static byte[] leggi(HttpURLConnection c) throws IOException {
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] b = new byte[4096];
            int n;
            while ((n = in.read(b)) > 0) {
                out.write(b, 0, n);
                if (out.size() > MASSIMO_CORPO) throw new IOException("risposta troppo grande");
            }
            return out.toByteArray();
        }
    }

    private static void scarta(HttpURLConnection c) {
        try {
            InputStream in = c.getResponseCode() >= 400 ? c.getErrorStream() : c.getInputStream();
            if (in != null) { byte[] b = new byte[1024]; while (in.read(b) > 0) { } in.close(); }
        } catch (IOException ignorato) { }
    }
}
