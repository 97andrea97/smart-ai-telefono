package app.smartai.telefono;

import android.content.Context;
import android.os.Bundle;
import android.os.PowerManager;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Motore nel telefono (25/12/2026, decisione di Andrea: la V deve funzionare tutta nell'app, senza PC acceso). Solo app V,
 * spento di serie (impostazioni). Acceso, il telefono fa la parte del PC con lo stesso protocollo (PROTOCOLLO.md,
 * pc\gestore.mjs e pc\orologio_voce.mjs): apre la busta dell'orologio con la sua chiave AES-256-GCM, controlla il PIN
 * (scrypt come il PC), tiene i contatori, raccoglie i pezzi di voce, chiede a Gemini trascrizione e risposta in una
 * chiamata, legge la risposta con la sintesi vocale di Android (24 kHz, a pezzi IMA ADPCM) e sigilla la risposta.
 * Firmware invariato. I dati dell'orologio (chiave, impronta del PIN, contatori) stanno cifrati nella Cassaforte.
 */
final class Motore {
    private Motore() { }

    static final String ACCESO = "motore_acceso";
    private static final int DIR_OROLOGIO = 0x4F, DIR_TELEFONO = 0x50;
    private static final String COD = "ima";
    private static final int MAX_ERRORI_PIN = 3, MAX_S = 60, AUDIO_HZ = 24000, PEZZO_ADPCM = 48000, PEZZO_PCM_BYTE = 192000;
    private static final long SCADENZA_MS = 2 * 60 * 1000L, RIPROVA_MS = 1000;
    private static final int MAX_TESTO = 300, MAX_RISPOSTA = 1500, MAX_RIGA = 100, MAX_RIGHE = 15, MAX_PEZZO_BYTE = 3 * 1024 * 1024;
    /** Margine sul contatore delle risposte quando si copiano i dati dal PC: le risposte del PC rimaste in giro restano piu' vecchie. */
    static final long MARGINE_CONTATORE = 1000;

    private static final ExecutorService lavoro = Executors.newSingleThreadExecutor();
    private static final SecureRandom caso = new SecureRandom();

    static boolean acceso(Context c) {
        return Variante.v(c) && Servizio.preferenze(c).getBoolean(ACCESO, false) && Cassaforte.ha(c, Cassaforte.OROLOGIO);
    }

    // ---- dati dell'orologio ----

    /** Controlla e salva i dati incollati da Andrea (il JSON del file del dispositivo V sul PC). Torna una riga di esito. */
    static String salvaDati(Context c, String incollato) {
        try {
            JSONObject s = new JSONObject(incollato.trim());
            String k = s.optString("chiave", "");
            JSONObject pin = s.optJSONObject("pin");
            if (!k.matches("[0-9a-fA-F]{64}")) return "Dati non validi: manca la chiave di 64 cifre esadecimali";
            if (pin == null || !pin.optString("sale").matches("[0-9a-fA-F]+") || !pin.optString("impronta").matches("[0-9a-fA-F]{64}"))
                return "Dati non validi: manca l'impronta del PIN";
            JSONObject n = new JSONObject();
            n.put("chiave", k.toLowerCase(Locale.ROOT));
            n.put("pin", new JSONObject().put("sale", pin.getString("sale")).put("impronta", pin.getString("impronta")));
            n.put("ultimoVisto", s.optLong("ultimoVisto", 0));
            n.put("contatorePc", s.optLong("contatorePc", 0) + MARGINE_CONTATORE);
            n.put("erroriPin", 0);
            n.put("sbloccatoFinoA", 0);
            n.put("scollegato", false);
            synchronized (Motore.class) { Cassaforte.salva(c, Cassaforte.OROLOGIO, n.toString()); }
            return "Dati dell'orologio salvati";
        } catch (Exception e) {
            return "Dati non validi: incolla tutto il file, dalle graffe di apertura a quelle di chiusura";
        }
    }

    /** Una riga per le impostazioni, senza segreti: contatori e sblocco. */
    static String riassunto(Context c) {
        String t = Cassaforte.leggi(c, Cassaforte.OROLOGIO);
        if (t == null) return "Dati dell'orologio: mancano";
        try {
            JSONObject s = new JSONObject(t);
            if (s.optBoolean("scollegato")) return "Orologio scollegato (tre PIN sbagliati): reincolla i dati";
            return "Dati dell'orologio presenti. Ultimo messaggio " + s.optLong("ultimoVisto") + ", ultima risposta " + s.optLong("contatorePc")
                    + (System.currentTimeMillis() < s.optLong("sbloccatoFinoA") ? ", sbloccato fino a mezzanotte" : ", bloccato");
        } catch (Exception e) { return "Dati dell'orologio: illeggibili"; }
    }

    // ---- busta ----

    /** Al posto di Ponte.invia: 200 con la busta di risposta, 200 vuoto se l'orologio non aspetta, 204 se la busta si ignora. */
    static Ponte.Esito invia(Context c, byte[] busta, boolean attendi) {
        byte[] r = ricevi(c.getApplicationContext(), busta);
        if (r == null) return new Ponte.Esito(204, new byte[0]);
        return new Ponte.Esito(200, attendi ? r : new byte[0]);
    }

    private static byte[] ricevi(Context c, byte[] busta) {
        synchronized (Motore.class) {
            try {
                String t = Cassaforte.leggi(c, Cassaforte.OROLOGIO);
                if (t == null) return null;
                JSONObject s = new JSONObject(t);
                if (s.optBoolean("scollegato") || s.optString("chiave", "").isEmpty()) return null;
                byte[] chiave = esa(s.getString("chiave"));
                if (busta.length < 29 || (busta[0] & 255) != DIR_OROLOGIO) return null;
                byte[] testo;
                try {
                    Cipher x = Cipher.getInstance("AES/GCM/NoPadding");
                    x.init(Cipher.DECRYPT_MODE, new SecretKeySpec(chiave, "AES"), new GCMParameterSpec(128, busta, 0, 12));
                    testo = x.doFinal(busta, 12, busta.length - 12);
                } catch (Exception e) { return null; }
                long contatore = 0;
                for (int k = 4; k < 12; k++) contatore = contatore << 8 | (busta[k] & 255);
                if (contatore <= s.optLong("ultimoVisto")) return null;
                s.put("ultimoVisto", contatore);
                Cassaforte.salva(c, Cassaforte.OROLOGIO, s.toString());

                JSONObject risposta;
                try {
                    Object o = new org.json.JSONTokener(new String(testo, StandardCharsets.UTF_8)).nextValue();
                    risposta = decidi(c, s, o instanceof JSONObject ? (JSONObject) o : new JSONObject());
                } catch (Exception e) {
                    Servizio.scrivi("motore: errore " + e.getClass().getSimpleName());
                    risposta = new JSONObject().put("ok", false).put("motivo", "errore");
                }
                boolean scollega = risposta.optBoolean("scollega");
                risposta.remove("scollega");
                long n = s.optLong("contatorePc") + 1;
                s.put("contatorePc", n);
                byte[] nonce = new byte[12];
                nonce[0] = (byte) DIR_TELEFONO;
                for (int k = 0; k < 8; k++) nonce[11 - k] = (byte) (n >>> (8 * k));
                Cipher x = Cipher.getInstance("AES/GCM/NoPadding");
                x.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(chiave, "AES"), new GCMParameterSpec(128, nonce));
                byte[] corpo = x.doFinal(risposta.toString().getBytes(StandardCharsets.UTF_8));
                byte[] fuori = new byte[12 + corpo.length];
                System.arraycopy(nonce, 0, fuori, 0, 12);
                System.arraycopy(corpo, 0, fuori, 12, corpo.length);
                if (scollega) {
                    s.put("scollegato", true);
                    s.put("chiave", "");
                    s.remove("pin");
                    s.put("sbloccatoFinoA", 0);
                    Servizio.scrivi("motore: tre PIN sbagliati, orologio scollegato");
                }
                Cassaforte.salva(c, Cassaforte.OROLOGIO, s.toString());
                return fuori;
            } catch (Exception e) {
                Servizio.scrivi("motore: busta non gestita (" + e.getClass().getSimpleName() + ")");
                return null;
            }
        }
    }

    private static JSONObject no(String motivo) throws Exception { return new JSONObject().put("ok", false).put("motivo", motivo); }

    private static JSONObject si() throws Exception { return new JSONObject().put("ok", true); }

    private static long mezzanotteDopo() {
        Calendar t = Calendar.getInstance();
        t.add(Calendar.DAY_OF_MONTH, 1);
        t.set(Calendar.HOUR_OF_DAY, 0);
        t.set(Calendar.MINUTE, 0);
        t.set(Calendar.SECOND, 0);
        t.set(Calendar.MILLISECOND, 0);
        return t.getTimeInMillis();
    }

    private static JSONObject decidi(Context c, JSONObject s, JSONObject m) throws Exception {
        String t = m.optString("t");
        if ("sblocca".equals(t)) {
            JSONObject pin = s.getJSONObject("pin");
            boolean giusto;
            try {
                byte[] prova = Scrypt.scrypt(m.optString("pin").getBytes(StandardCharsets.UTF_8), esa(pin.getString("sale")), 16384, 8, 1, 32);
                giusto = MessageDigest.isEqual(prova, esa(pin.getString("impronta")));
            } catch (IllegalArgumentException e) { giusto = false; }
            if (giusto) {
                s.put("erroriPin", 0);
                s.put("sbloccatoFinoA", mezzanotteDopo());
                return si().put("scade", s.getLong("sbloccatoFinoA")).put("cod", COD);
            }
            int errori = s.optInt("erroriPin") + 1;
            s.put("erroriPin", errori);
            if (errori >= MAX_ERRORI_PIN) return no("scollegato").put("scollega", true);
            return no("pin_errato").put("rimasti", MAX_ERRORI_PIN - errori);
        }
        if ("batteria".equals(t) || "schermo".equals(t)) return si();
        if (System.currentTimeMillis() >= s.optLong("sbloccatoFinoA")) return no("bloccato");
        if ("stato".equals(t)) return si().put("scade", s.getLong("sbloccatoFinoA")).put("cod", COD);
        if ("blocca".equals(t)) { s.put("sbloccatoFinoA", 0); return si(); }
        if ("voce".equals(t)) return pezzo(c, m);
        if ("voce_stato".equals(t)) return statoVoce(m);
        if ("voce_audio".equals(t)) return audio(m);
        if ("voce_conferma".equals(t)) return no("senza_audio");
        if ("nuova".equals(t)) return si();
        if ("lista".equals(t)) return lista(c);
        if ("agenda".equals(t)) return agenda(c);
        if ("mail".equals(t)) return si().put("righe", new JSONArray()).put("nota", "Mail non ancora attive");
        if ("silenzioso".equals(t)) {
            if (m.has("v") && m.optInt("v", -1) != 0 && m.optInt("v", -1) != 1) return no("formato");
            return si().put("sil", 0);
        }
        if ("punto".equals(t)) {
            JSONArray sez = new JSONArray();
            String[] k = {"fatto", "lavoro", "coda", "domande"};
            for (String x : k) sez.put(new JSONObject().put("k", x).put("n", 0).put("v", new JSONArray()));
            return si().put("id", JSONObject.NULL).put("quando", 0).put("audio", false).put("letto", true).put("rv", true)
                    .put("mv", new JSONObject()).put("ef", new JSONArray()).put("sil", 0).put("ts", System.currentTimeMillis() / 1000).put("s", sez);
        }
        if ("punto_letto".equals(t) || "punto_visto".equals(t)) return si();
        if ("aggiorna".equals(t)) return no("non_ancora");
        return no("sconosciuto");
    }

    // ---- schermate Lista e Oggi ----

    private static JSONObject lista(Context c) throws Exception {
        JSONArray a = Lista.aperte(c), righe = new JSONArray();
        for (int k = 0; k < a.length() && righe.length() < MAX_RIGHE; k++) righe.put(perOrologio(Lista.riga(a.getJSONObject(k)), MAX_RIGA));
        return si().put("righe", righe).put("nota", righe.length() == 0 ? "Lista vuota" : JSONObject.NULL);
    }

    private static JSONObject agenda(Context c) throws Exception {
        JSONArray righe = new JSONArray();
        JSONArray e = Calendario.giorno(c, "");
        for (int k = 0; k < e.length() && righe.length() < MAX_RIGHE; k++) {
            JSONObject x = e.getJSONObject(k);
            righe.put(perOrologio(x.optString("ora") + " " + x.optString("titolo"), MAX_RIGA));
        }
        String oggi = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new java.util.Date());
        JSONArray p = Lista.leggi(c, "", oggi);
        for (int k = 0; k < p.length() && righe.length() < MAX_RIGHE; k++) righe.put(perOrologio(Lista.riga(p.getJSONObject(k)), MAX_RIGA));
        String nota = righe.length() > 0 ? null : Calendario.permesso(c) ? "Niente in agenda oggi" : "Calendario non consentito nell'app";
        return si().put("righe", righe).put("nota", nota == null ? JSONObject.NULL : nota);
    }

    // ---- voce dall'orologio ----

    private static final class Registrazione {
        String r; int hz; long ultimo; int byteTot;
        final Map<Integer, byte[]> pezzi = new HashMap<>();
    }

    private static final class Messaggio {
        volatile String stato = "trascrivo", nota = "Trascrivo...", testo, risposta;
        volatile short[] audio;
        volatile boolean tagliata;
        final long quando = System.currentTimeMillis();
    }

    private static Registrazione reg;
    private static String chiusaR, chiusaId;
    private static int chiusaN;
    private static long chiusaQuando;
    private static final Map<String, Messaggio> messaggi = new LinkedHashMap<>();

    private static JSONObject pezzo(final Context c, JSONObject m) throws Exception {
        String r = m.optString("r");
        int i = m.optInt("i", -1), hz = m.optInt("hz", 0);
        boolean fine = m.optBoolean("fine");
        if (!r.matches("[0-9a-f]{8,32}") || i < 0 || i > 999 || (hz != 16000 && hz != 24000)) return no("formato");
        if (!(m.opt("pcm") instanceof String)) return no("formato");
        String cod = m.has("cod") ? m.optString("cod") : null;
        if (cod != null && !COD.equals(cod)) return no("formato");
        byte[] dati;
        try { dati = Base64.decode(m.getString("pcm"), Base64.DEFAULT); } catch (IllegalArgumentException e) { return no("formato"); }
        if (cod != null) {
            int n = m.optInt("n", 0);
            if (n < 1 || n * 2 > MAX_PEZZO_BYTE) return no("formato");
            dati = Adpcm.decodifica(dati, n);
            if (dati == null) return no("formato");
        }
        if (dati.length == 0 || dati.length % 2 != 0 || dati.length > MAX_PEZZO_BYTE) return no("formato");

        long ora = System.currentTimeMillis();
        if (r.equals(chiusaR) && (reg == null || !reg.r.equals(r)) && ora - chiusaQuando <= SCADENZA_MS && i < chiusaN) {
            if (fine && i == chiusaN - 1) return si().put("id", chiusaId).put("riprova_ms", RIPROVA_MS).put("cod", COD);
            if (!fine) return si().put("ricevuti", chiusaN);
        }
        if (reg == null || !reg.r.equals(r) || ora - reg.ultimo > SCADENZA_MS) {
            reg = new Registrazione();
            reg.r = r;
            reg.hz = hz;
        }
        if (reg.hz != hz) { reg = null; return no("formato"); }
        byte[] prima = reg.pezzi.get(i);
        int tot = reg.byteTot - (prima == null ? 0 : prima.length) + dati.length;
        if (tot > MAX_S * hz * 2) { reg = null; return no("troppo_lungo"); }
        reg.byteTot = tot;
        reg.pezzi.put(i, dati);
        reg.ultimo = ora;
        if (!fine) return si().put("ricevuti", reg.pezzi.size());

        int n = i + 1;
        boolean tutti = reg.pezzi.size() == n;
        for (Integer k : reg.pezzi.keySet()) if (k >= n) tutti = false;
        if (!tutti) { int ric = reg.pezzi.size(); reg = null; return no("incompleto").put("ricevuti", ric).put("attesi", n); }
        ByteArrayOutputStream pcm = new ByteArrayOutputStream();
        for (int k = 0; k < n; k++) pcm.write(reg.pezzi.get(k));
        final byte[] wav = wavDa(pcm.toByteArray(), reg.hz);
        reg = null;
        byte[] b = new byte[16];
        caso.nextBytes(b);
        final String id = esa(b);
        final Messaggio x = new Messaggio();
        messaggi.put(id, x);
        pulisci();
        chiusaR = r; chiusaN = n; chiusaId = id; chiusaQuando = ora;
        final Context app = c.getApplicationContext();
        lavoro.execute(new Runnable() { @Override public void run() { lavora(app, wav, x); } });
        Servizio.scrivi("motore: voce ricevuta, " + n + " pezzi, " + (wav.length / (2 * hz)) + " s");
        return si().put("id", id).put("riprova_ms", RIPROVA_MS).put("cod", COD);
    }

    private static void pulisci() {
        long ora = System.currentTimeMillis();
        Iterator<Map.Entry<String, Messaggio>> it = messaggi.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Messaggio> e = it.next();
            if (messaggi.size() > 10 || ora - e.getValue().quando > 60 * 60 * 1000L) it.remove();
        }
    }

    private static void lavora(Context c, byte[] wav, Messaggio x) {
        PowerManager.WakeLock w = c.getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "smartai:motore");
        w.acquire(3 * 60 * 1000L);
        try {
            long t0 = System.currentTimeMillis();
            Gemini.Esito e = Gemini.chiedi(c, wav);
            x.testo = e.testo;
            x.risposta = e.risposta;
            Servizio.scrivi("motore: Gemini in " + (System.currentTimeMillis() - t0) + " ms");
            x.stato = "in_lavoro";
            x.nota = "Preparo la voce...";
            try {
                short[] a = Parla.sintetizza(c, perOrologio(e.risposta, MAX_RISPOSTA));
                if (a != null && a.length > MAX_S * AUDIO_HZ) {
                    short[] t = new short[MAX_S * AUDIO_HZ];
                    System.arraycopy(a, 0, t, 0, t.length);
                    a = t;
                    x.tagliata = true;
                }
                x.audio = a;
            } catch (Exception z) {
                Servizio.scrivi("motore: voce non preparata (" + z.getClass().getSimpleName() + ")");
            }
            x.nota = null;
            x.stato = "fatto";
        } catch (Exception e) {
            x.nota = e.getMessage() == null ? "Errore" : e.getMessage();
            x.stato = "errore";
            Servizio.scrivi("motore: " + x.nota);
        } finally {
            if (w.isHeld()) w.release();
        }
    }

    private static JSONObject statoVoce(JSONObject m) throws Exception {
        String id = m.optString("id");
        if (!id.matches("[0-9a-f]{32}")) return no("formato");
        Messaggio x = messaggi.get(id);
        if (x == null) return si().put("stato", "sparito").put("fine", true).put("testo", JSONObject.NULL).put("risposta", JSONObject.NULL)
                .put("nota", "Messaggio non piu' in elenco");
        boolean fine = "fatto".equals(x.stato) || "errore".equals(x.stato);
        boolean audio = "fatto".equals(x.stato) && x.audio != null && x.audio.length > 0;
        JSONObject r = si().put("stato", x.stato).put("fine", fine);
        if (!fine) r.put("riprova_ms", RIPROVA_MS);
        r.put("testo", x.testo == null || x.testo.isEmpty() ? JSONObject.NULL : perOrologio(x.testo, MAX_TESTO));
        r.put("risposta", "fatto".equals(x.stato) && x.risposta != null ? perOrologio(x.risposta, MAX_RISPOSTA) : JSONObject.NULL);
        r.put("nota", x.nota == null ? JSONObject.NULL : perOrologio(x.nota, MAX_TESTO));
        return r.put("audio", audio).put("parla", audio).put("file", new JSONArray()).put("cod", COD);
    }

    private static JSONObject audio(JSONObject m) throws Exception {
        String id = m.optString("id");
        int i = m.optInt("i", -1);
        if (!id.matches("[0-9a-f]{32}") || i < 0 || i > 999) return no("formato");
        String cod = m.has("cod") ? m.optString("cod") : null;
        if (cod != null && !COD.equals(cod)) return no("formato");
        Messaggio x = messaggi.get(id);
        if (x == null || !"fatto".equals(x.stato) || x.audio == null || x.audio.length == 0) return no("senza_audio");
        short[] a = x.audio;
        int perPezzo = cod != null ? PEZZO_ADPCM : PEZZO_PCM_BYTE / 2;
        int pezzi = (a.length + perPezzo - 1) / perPezzo;
        if (i >= pezzi) return no("formato");
        int da = i * perPezzo, n = Math.min(perPezzo, a.length - da);
        JSONObject r = si().put("hz", AUDIO_HZ).put("i", i).put("pezzi", pezzi).put("campioni", a.length).put("tagliata", x.tagliata);
        if (cod != null) return r.put("cod", COD).put("n", n).put("pcm", Base64.encodeToString(Adpcm.codifica(a, da, n), Base64.NO_WRAP));
        byte[] p = new byte[n * 2];
        for (int k = 0; k < n; k++) { p[2 * k] = (byte) a[da + k]; p[2 * k + 1] = (byte) (a[da + k] >> 8); }
        return r.put("pcm", Base64.encodeToString(p, Base64.NO_WRAP));
    }

    // ---- utilita' ----

    static byte[] wavDa(byte[] pcm, int hz) {
        byte[] w = new byte[44 + pcm.length];
        int[] campi = {0x46464952, 36 + pcm.length, 0x45564157, 0x20746d66, 16};
        for (int k = 0; k < 5; k++) le32(w, k * 4, campi[k]);
        w[20] = 1; w[22] = 1;
        le32(w, 24, hz);
        le32(w, 28, hz * 2);
        w[32] = 2; w[34] = 16;
        le32(w, 36, 0x61746164);
        le32(w, 40, pcm.length);
        System.arraycopy(pcm, 0, w, 44, pcm.length);
        return w;
    }

    private static void le32(byte[] b, int i, int v) { b[i] = (byte) v; b[i + 1] = (byte) (v >> 8); b[i + 2] = (byte) (v >> 16); b[i + 3] = (byte) (v >> 24); }

    /** Solo ASCII per lo schermo dell'orologio: vocali accentate con l'apostrofo, virgolette e trattini semplici, niente markdown. */
    static String perOrologio(String s, int max) {
        if (s == null) return "";
        String d = Normalizer.normalize(s, Normalizer.Form.NFD);
        StringBuilder b = new StringBuilder();
        for (int k = 0; k < d.length(); k++) {
            char ch = d.charAt(k);
            if (ch >= 0x300 && ch <= 0x36F) { if (b.length() > 0 && "aeiouAEIOU".indexOf(b.charAt(b.length() - 1)) >= 0 && (ch == 0x300 || ch == 0x301)) b.append('\''); continue; }
            if (ch == 0x2018 || ch == 0x2019) b.append('\'');
            else if (ch == 0x201C || ch == 0x201D || ch == 0xAB || ch == 0xBB) b.append('"');
            else if (ch == 0x2013 || ch == 0x2014) b.append('-');
            else if (ch == 0x2026) b.append("...");
            else if (ch == '*' || ch == '#' || ch == '`' || ch == '_') continue;
            else if (ch == '\n' || ch == '\r' || ch == '\t') b.append(' ');
            else if (ch >= 32 && ch < 127) b.append(ch);
        }
        String r = b.toString().replaceAll(" {2,}", " ").trim();
        return r.length() <= max ? r : r.substring(0, Math.max(0, max - 3)).trim() + "...";
    }

    static byte[] esa(String h) {
        byte[] b = new byte[h.length() / 2];
        for (int k = 0; k < b.length; k++) b[k] = (byte) Integer.parseInt(h.substring(2 * k, 2 * k + 2), 16);
        return b;
    }

    static String esa(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format(Locale.ROOT, "%02x", x & 255));
        return s.toString();
    }

    /** La sintesi vocale di Android, in italiano, a 24 kHz mono. */
    static final class Parla {
        private Parla() { }

        private static TextToSpeech tts;
        private static volatile boolean pronta;

        static synchronized short[] sintetizza(Context c, String testo) throws Exception {
            if (testo == null || testo.isEmpty()) return null;
            if (tts == null || !pronta) {
                final CountDownLatch avvio = new CountDownLatch(1);
                final boolean[] ok = new boolean[1];
                tts = new TextToSpeech(c, new TextToSpeech.OnInitListener() { @Override public void onInit(int stato) {
                    ok[0] = stato == TextToSpeech.SUCCESS;
                    avvio.countDown();
                } });
                if (!avvio.await(15, TimeUnit.SECONDS) || !ok[0]) { tts = null; throw new Exception("sintesi vocale non pronta"); }
                tts.setLanguage(Locale.ITALIAN);
                pronta = true;
            }
            final CountDownLatch fatto = new CountDownLatch(1);
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String u) { }
                @Override public void onDone(String u) { fatto.countDown(); }
                @Override public void onError(String u) { fatto.countDown(); }
            });
            File f = new File(c.getCacheDir(), "risposta.wav");
            try {
                if (tts.synthesizeToFile(testo, new Bundle(), f, "risposta") != TextToSpeech.SUCCESS) throw new Exception("sintesi rifiutata");
                if (!fatto.await(60, TimeUnit.SECONDS)) throw new Exception("sintesi troppo lenta");
                return leggiWav(f);
            } finally {
                if (f.exists() && !f.delete()) Servizio.scrivi("motore: file della voce non cancellato");
            }
        }

        private static short[] leggiWav(File f) throws Exception {
            byte[] w;
            try (InputStream in = new FileInputStream(f)) {
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                byte[] b = new byte[16384];
                int n;
                while ((n = in.read(b)) > 0) o.write(b, 0, n);
                w = o.toByteArray();
            }
            int hz = 0, canali = 1, bit = 16, p = 12;
            while (p + 8 <= w.length) {
                String nome = new String(w, p, 4, StandardCharsets.US_ASCII);
                int l = (w[p + 4] & 255) | (w[p + 5] & 255) << 8 | (w[p + 6] & 255) << 16 | (w[p + 7] & 255) << 24;
                if (nome.equals("fmt ")) {
                    canali = (w[p + 10] & 255) | (w[p + 11] & 255) << 8;
                    hz = (w[p + 12] & 255) | (w[p + 13] & 255) << 8 | (w[p + 14] & 255) << 16 | (w[p + 15] & 255) << 24;
                    bit = (w[p + 22] & 255) | (w[p + 23] & 255) << 8;
                } else if (nome.equals("data")) {
                    if (bit != 16 || hz <= 0 || canali < 1) throw new Exception("voce in formato inatteso");
                    int fine = l <= 0 || p + 8 + l > w.length ? w.length : p + 8 + l;
                    int n = (fine - p - 8) / (2 * canali);
                    short[] s = new short[n];
                    for (int k = 0; k < n; k++) { int j = p + 8 + k * 2 * canali; s[k] = (short) ((w[j] & 255) | (w[j + 1] << 8)); }
                    return ricampiona(s, hz, AUDIO_HZ);
                }
                p += 8 + l + (l & 1);
            }
            throw new Exception("voce senza dati");
        }

        private static short[] ricampiona(short[] s, int da, int a) {
            if (da == a || s.length == 0) return s;
            int n = (int) ((long) s.length * a / da);
            short[] r = new short[n];
            for (int k = 0; k < n; k++) {
                double x = (double) k * da / a;
                int i = (int) x;
                double f = x - i;
                int v1 = s[Math.min(i, s.length - 1)], v2 = s[Math.min(i + 1, s.length - 1)];
                r[k] = (short) Math.round(v1 + (v2 - v1) * f);
            }
            return r;
        }
    }
}
