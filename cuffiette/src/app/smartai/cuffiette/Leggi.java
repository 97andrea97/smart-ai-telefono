package app.smartai.cuffiette;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * "Leggi l'ultima risposta di smart-AI" (29/12/2026): GET /api/voce del PC, sola lettura, la stessa che usa la webapp
 * (pc\servizio.mjs: elenco dei messaggi, il piu' recente per primo, con il campo risposta); la prima risposta non vuota
 * la legge la sintesi vocale del telefono in italiano, sull'uscita audio attiva (le cuffiette, se collegate). La musica
 * va in pausa mentre legge e riparte dopo. Una seconda richiesta mentre legge la ferma.
 */
final class Leggi {
    private static final int MASSIMO = 6000;      // caratteri letti al massimo; il resto si legge nell'app smart-AI
    private static final int PEZZO = 3000;        // sotto il limite di una frase della sintesi (di solito 4000)
    private static Leggi corrente;                // solo sul filo principale

    private final Context c;
    private final Runnable fine;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final AudioManager am;
    private final AudioAttributes aa = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build();
    private final AudioFocusRequest fuoco;
    private TextToSpeech tts;
    private boolean chiusa;

    private Leggi(Context c, Runnable fine) {
        this.c = c;
        this.fine = fine;
        am = c.getSystemService(AudioManager.class);
        // GAIN_TRANSIENT, non MAY_DUCK (31/12/2026, Andrea): la musica (Spotify, lettori) si ferma mentre legge e riparte dopo.
        fuoco = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(aa).build();
    }

    /** Dal filo principale. fine (se c'e') gira sul filo principale quando ha finito o si e' fermata. */
    static void avvia(Context ctx, Runnable fine) {
        if (corrente != null) { corrente.chiudi(); if (fine != null) fine.run(); return; }
        final Leggi l = new Leggi(ctx.getApplicationContext(), fine);
        corrente = l;
        new Thread(new Runnable() { @Override public void run() { l.scarica(); } }, "leggi").start();
    }

    /** Ferma la lettura in corso; false se non ce n'era. Dal filo principale. */
    static boolean fermaCorrente() {
        if (corrente == null) return false;
        corrente.chiudi();
        return true;
    }

    private void scarica() {
        String t;
        try { t = ultimaRisposta(); } catch (Exception e) {
            Log.w(Voce.REGISTRO, "ultima risposta: " + e.getClass().getSimpleName());
            t = null;
            Voce.avvisa(c, "PC non raggiunto", "Tailscale e' acceso sul telefono?");
            h.post(new Runnable() { @Override public void run() { chiudi(); } });
            return;
        }
        if (t == null) Voce.avvisa(c, "Nessuna risposta da leggere", "Il PC non ha ancora risposte.");
        final String testo = t;
        h.post(new Runnable() { @Override public void run() { if (testo == null) chiudi(); else parla(testo); } });
    }

    private static String ultimaRisposta() throws Exception {
        HttpURLConnection k = (HttpURLConnection) new URL(Voce.PC + "/api/voce").openConnection();
        k.setConnectTimeout(8000);
        k.setReadTimeout(20000);
        k.setUseCaches(false);
        k.setInstanceFollowRedirects(false);
        k.setRequestProperty("Accept", "application/json");
        try {
            int st = k.getResponseCode();
            if (st != 200) throw new Exception("PC " + st);
            InputStream in = k.getInputStream();
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            in.close();
            JSONArray m = new JSONObject(new String(b.toByteArray(), "UTF-8")).optJSONArray("messaggi");
            if (m == null) return null;
            for (int i = 0; i < m.length(); i++) {
                JSONObject x = m.optJSONObject(i);
                if (x == null || x.optBoolean("da_sbloccare")) continue;
                Object r = x.opt("risposta");
                if (r instanceof String) {
                    String p = pulisci((String) r);
                    if (!p.isEmpty()) return p;
                }
            }
            return null;
        } finally {
            k.disconnect();
        }
    }

    /** Testo da leggere: senza codice, indirizzi e segni del markdown. */
    static String pulisci(String s) {
        s = s.replaceAll("(?s)```.*?```", " (codice nell'app) ");
        s = s.replaceAll("\\[([^\\]]*)\\]\\([^)]*\\)", "$1");
        s = s.replaceAll("https?://\\S+", " (indirizzo) ");
        s = s.replaceAll("[*_#`>|~]", " ");
        s = s.replaceAll("[ \\t]+", " ").replaceAll("\\s*\\n\\s*", "\n").trim();
        if (s.length() > MASSIMO) s = s.substring(0, MASSIMO) + ". Il resto e' nell'app smart-AI.";
        return s;
    }

    private void parla(final String testo) {
        if (chiusa) return;
        tts = new TextToSpeech(c, new TextToSpeech.OnInitListener() {
            @Override public void onInit(final int esito) {
                h.post(new Runnable() { @Override public void run() { pronta(esito, testo); } });
            }
        });
    }

    private void pronta(int esito, String testo) {
        if (chiusa || tts == null) return;
        if (esito != TextToSpeech.SUCCESS) { Voce.avvisa(c, "Sintesi vocale assente", "Installa o attiva una voce nelle impostazioni."); chiudi(); return; }
        int lingua = tts.setLanguage(Locale.ITALIAN);
        if (lingua == TextToSpeech.LANG_MISSING_DATA || lingua == TextToSpeech.LANG_NOT_SUPPORTED) {
            Voce.avvisa(c, "Manca la voce italiana", "Scaricala nelle impostazioni della sintesi vocale.");
            chiudi();
            return;
        }
        tts.setAudioAttributes(aa);
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) { }
            @Override public void onDone(String id) { if ("ultimo".equals(id)) dopo(); }
            @Override @SuppressWarnings("deprecation") public void onError(String id) { dopo(); }
            @Override public void onError(String id, int codice) { dopo(); }
        });
        am.requestAudioFocus(fuoco);
        List<String> pezzi = pezzi(testo);
        for (int i = 0; i < pezzi.size(); i++) {
            tts.speak(pezzi.get(i), TextToSpeech.QUEUE_ADD, null, i == pezzi.size() - 1 ? "ultimo" : "p" + i);
        }
    }

    private void dopo() { h.post(new Runnable() { @Override public void run() { chiudi(); } }); }

    /** Pezzi sotto PEZZO caratteri, tagliati a fine frase quando si puo'. */
    private static List<String> pezzi(String s) {
        List<String> l = new ArrayList<String>();
        while (s.length() > PEZZO) {
            int i = Math.max(s.lastIndexOf(". ", PEZZO), s.lastIndexOf('\n', PEZZO));
            int fino = i >= PEZZO / 2 ? i + 1 : PEZZO;
            l.add(s.substring(0, fino));
            s = s.substring(fino).trim();
        }
        if (!s.isEmpty()) l.add(s);
        return l;
    }

    private void chiudi() {
        if (chiusa) return;
        chiusa = true;
        if (tts != null) {
            try { tts.stop(); tts.shutdown(); } catch (RuntimeException ignorato) { }
            tts = null;
        }
        am.abandonAudioFocusRequest(fuoco);
        if (corrente == this) corrente = null;
        if (fine != null) fine.run();
    }
}
