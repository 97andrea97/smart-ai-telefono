package app.smartai.cuffiette;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFocusRequest;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.SecureRandom;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Registra dal microfono delle cuffiette Bluetooth (canale SCO) e manda il .wav al PC (29/12/2026, dall'ex Cuffietta.java
 * dell'app A). Segnale di inizio e di fine; si ferma con finisci(), dopo 4 secondi di silenzio (prima 2: tagliava le pause, 31/12/2026) o a 60 secondi; annulla()
 * butta via. Il .wav va al servizio del PC come messaggio veloce "parla e invia": POST /api/voce, la rotta della webapp,
 * che finisce in voce.ricevi come l'audio dell'orologio. Niente chiavi: il PC riconosce Andrea dal tailnet (Tailscale
 * acceso sul telefono). Una registrazione alla volta, su un filo suo.
 */
final class Voce {
    static final String PC = "https://nitrov16-andr.tail57d9c1.ts.net:8447";
    static final String REGISTRO = "smart-AI cuffiette";
    private static final int HZ = 16000;
    private static final int FINESTRA = HZ / 10;          // 100 ms di campioni
    private static final long MASSIMO_MS = 60000, SILENZIO_MS = 4000, ATTESA_VOCE_MS = 8000;
    private static final String CANALE = "esiti_v2";
    private static final int NOTIFICA = 41;

    /** Chi mostra a che punto e' la registrazione (la schermata trasparente o la notifica di Ascolto). */
    interface Stato { void mostra(String testo); }

    private static volatile Voce corrente;

    private final Context c;
    private final Stato stato;
    private volatile boolean basta, annullata;

    private Voce(Context c, Stato stato) { this.c = c; this.stato = stato; }

    static boolean inCorso() { return corrente != null; }

    /** Chiude la registrazione in corso e la manda; false se non ce n'era. */
    static boolean finisciCorrente() {
        Voce v = corrente;
        if (v == null) return false;
        v.finisci();
        return true;
    }

    /** Butta via la registrazione in corso; false se non ce n'era. */
    static boolean annullaCorrente() {
        Voce v = corrente;
        if (v == null) return false;
        v.annulla();
        return true;
    }

    void finisci() { basta = true; }

    void annulla() { annullata = true; basta = true; }

    static boolean microfono(Context c) {
        return c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    /** Parte su un filo suo; fine (se c'e') gira alla fine sul filo della registrazione. null se non e' partita. */
    static synchronized Voce avvia(Context ctx, Stato stato, final Runnable fine) {
        if (corrente != null) return null;
        Context app = ctx.getApplicationContext();
        if (!microfono(app)) {
            avvisa(app, "Microfono non concesso", "Apri smart-AI cuffiette e consenti il microfono.");
            return null;
        }
        final Voce v = new Voce(app, stato);
        corrente = v;
        new Thread(new Runnable() { @Override public void run() {
            try { v.lavora(); } finally {
                corrente = null;
                if (fine != null) fine.run();
            }
        } }, "voce").start();
        return v;
    }

    private void mostra(String t) { if (stato != null) stato.mostra(t); }

    private void lavora() {
        AudioManager am = c.getSystemService(AudioManager.class);
        PowerManager.WakeLock sveglio = prendiSveglio();
        ToneGenerator tono = null;
        byte[] pcm = null;
        boolean cuffie = false;
        // La musica (Spotify, lettori) va in pausa mentre registro e riparte alla fine (31/12/2026, Andrea).
        AudioFocusRequest fuoco = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()).build();
        try { if (am != null) am.requestAudioFocus(fuoco); } catch (RuntimeException x) { Log.w(REGISTRO, "fuoco audio negato"); }
        try {
            Tasti.statoBolla(Tasti.STATO_REGISTRA);
            if (haCuffieSco(am)) {
                mostra("Collego le cuffiette...");
                am.setMode(AudioManager.MODE_IN_COMMUNICATION);
                cuffie = collegaCuffie(am);
                if (!cuffie) scollegaCuffie(am);
            }
            int streamTono = cuffie ? AudioManager.STREAM_VOICE_CALL : AudioManager.STREAM_MUSIC;
            try { tono = new ToneGenerator(streamTono, cuffie ? 90 : 75); } catch (RuntimeException x) { tono = null; }
            if (tono != null) tono.startTone(ToneGenerator.TONE_PROP_BEEP, 150);
            Thread.sleep(250);
            mostra(cuffie ? "Ascolto. Tocca per finire" : "Ascolto dal telefono. Volume su x2 o tocca per finire");
            pcm = registra(am, cuffie);
            if (tono != null) tono.startTone(annullata ? ToneGenerator.TONE_PROP_NACK : ToneGenerator.TONE_PROP_ACK, 200);
            if (!cuffie) Comandi.vibra(c, true);
            Thread.sleep(300);
        } catch (Exception e) {
            Log.w(REGISTRO, "errore " + e.getClass().getSimpleName());
            pcm = null;
        } finally {
            if (tono != null) tono.release();
            if (cuffie) scollegaCuffie(am);
            try { if (am != null) am.abandonAudioFocusRequest(fuoco); } catch (RuntimeException ignorato) { }
        }
        try {
            if (annullata) {
                Tasti.statoBolla(Tasti.STATO_PRONTO);
                avvisa(c, "Registrazione annullata", "Non ho mandato niente.");
            } else if (pcm == null) {
                Tasti.statoBolla(Tasti.STATO_ERRORE);
                avvisa(c, "Niente da mandare", "Non ho sentito la voce.");
            } else {
                Tasti.statoBolla(Tasti.STATO_INVIA);
                mostra("Mando a smart-AI...");
                invia(wav(pcm));
            }
        } finally {
            if (sveglio != null) {
                try { if (sveglio.isHeld()) sveglio.release(); } catch (RuntimeException ignorato) { }
            }
        }
    }

    /** Tiene sveglio il processore durante registrazione e invio anche a schermo spento (timeout di sicurezza 95 s). */
    private PowerManager.WakeLock prendiSveglio() {
        try {
            PowerManager pm = c.getSystemService(PowerManager.class);
            if (pm == null) return null;
            PowerManager.WakeLock w = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "smartai:voce");
            w.setReferenceCounted(false);
            w.acquire(MASSIMO_MS + 35000);
            return w;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** true se c'e' almeno un microfono Bluetooth SCO collegato (evita MODE_IN_COMMUNICATION sul telefono da solo). */
    private static boolean haCuffieSco(AudioManager am) {
        if (am == null) return false;
        if (Build.VERSION.SDK_INT >= 31) {
            for (AudioDeviceInfo d : am.getAvailableCommunicationDevices()) {
                if (d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) return true;
            }
            return false;
        }
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
            if (d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) return true;
        }
        return false;
    }

    /** true se l'audio passa dalle cuffiette Bluetooth (canale SCO). */
    private boolean collegaCuffie(AudioManager am) throws InterruptedException {
        if (Build.VERSION.SDK_INT >= 31) {
            for (AudioDeviceInfo d : am.getAvailableCommunicationDevices()) {
                if (d.getType() != AudioDeviceInfo.TYPE_BLUETOOTH_SCO) continue;
                if (!am.setCommunicationDevice(d)) return false;
                for (int i = 0; i < 30; i++) {
                    AudioDeviceInfo x = am.getCommunicationDevice();
                    if (x != null && x.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) return true;
                    Thread.sleep(100);
                }
                return true;
            }
            return false;
        }
        if (!am.isBluetoothScoAvailableOffCall()) return false;
        final CountDownLatch su = new CountDownLatch(1);
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override public void onReceive(Context x, Intent i) {
                if (i.getIntExtra(AudioManager.EXTRA_SCO_AUDIO_STATE, -1) == AudioManager.SCO_AUDIO_STATE_CONNECTED) su.countDown();
            }
        };
        c.registerReceiver(r, new IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED));
        try {
            am.startBluetoothSco();
            am.setBluetoothScoOn(true);
            return su.await(4, TimeUnit.SECONDS);
        } finally {
            try { c.unregisterReceiver(r); } catch (RuntimeException ignorato) { }
        }
    }

    private static void scollegaCuffie(AudioManager am) {
        try {
            if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice();
            else { am.setBluetoothScoOn(false); am.stopBluetoothSco(); }
            am.setMode(AudioManager.MODE_NORMAL);
        } catch (RuntimeException ignorato) { }
    }

    /** PCM 16 bit little endian a 16 kHz, oppure null se non c'era voce. */
    private byte[] registra(AudioManager am, boolean cuffie) {
        int min = AudioRecord.getMinBufferSize(HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int buf = Math.max(min, HZ * 2);
        int sorgente = cuffie ? MediaRecorder.AudioSource.VOICE_COMMUNICATION : MediaRecorder.AudioSource.VOICE_RECOGNITION;
        AudioRecord r = new AudioRecord(sorgente, HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, buf);
        if (r.getState() != AudioRecord.STATE_INITIALIZED && !cuffie) {
            r.release();
            r = new AudioRecord(MediaRecorder.AudioSource.MIC, HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, buf);
        }
        try {
            if (r.getState() != AudioRecord.STATE_INITIALIZED) { Log.w(REGISTRO, "microfono non disponibile"); return null; }
            if (cuffie) {
                for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
                    if (d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) { r.setPreferredDevice(d); break; }
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            short[] f = new short[FINESTRA];
            boolean voce = false;
            double fondo = -1;
            long inizio = SystemClock.elapsedRealtime(), ultimaVoce = 0;
            r.startRecording();
            while (!basta) {
                int n = r.read(f, 0, f.length);
                if (n <= 0) break;
                double somma = 0;
                for (int k = 0; k < n; k++) {
                    out.write(f[k]);
                    out.write(f[k] >> 8);
                    somma += (double) f[k] * f[k];
                }
                double e = Math.sqrt(somma / n);
                long t = SystemClock.elapsedRealtime() - inizio;
                // Soglia della voce: almeno 2,2 volte il fondo piu' basso sentito finora, minimo 250.
                fondo = fondo < 0 ? e : Math.min(fondo, e);
                if (t > 200 && e > Math.max(250, fondo * 2.2)) { voce = true; ultimaVoce = t; }
                if (voce && t - ultimaVoce >= SILENZIO_MS) break;
                if (!voce && t >= ATTESA_VOCE_MS) break;
                if (t >= MASSIMO_MS) break;
            }
            r.stop();
            return (voce || basta) && out.size() > (HZ * 4) / 5 ? out.toByteArray() : null;
        } finally {
            r.release();
        }
    }

    private static byte[] wav(byte[] pcm) {
        byte[] w = new byte[44 + pcm.length];
        System.arraycopy("RIFF".getBytes(), 0, w, 0, 4);
        le32(w, 4, 36 + pcm.length);
        System.arraycopy("WAVEfmt ".getBytes(), 0, w, 8, 8);
        le32(w, 16, 16);
        w[20] = 1;                 // PCM
        w[22] = 1;                 // mono
        le32(w, 24, HZ);
        le32(w, 28, HZ * 2);
        w[32] = 2;                 // byte per campione
        w[34] = 16;                // bit
        System.arraycopy("data".getBytes(), 0, w, 36, 4);
        le32(w, 40, pcm.length);
        System.arraycopy(pcm, 0, w, 44, pcm.length);
        return w;
    }

    private static void le32(byte[] b, int i, int v) {
        b[i] = (byte) v; b[i + 1] = (byte) (v >> 8); b[i + 2] = (byte) (v >> 16); b[i + 3] = (byte) (v >> 24);
    }

    // POST /api/voce?veloce=1&modo=invia: messaggio veloce, niente conferma, la conversazione la sceglie lo smistamento.
    // chiave: una per registrazione, cosi' il PC non lo fa partire due volte.
    private void invia(byte[] wav) {
        byte[] caso = new byte[8];
        new SecureRandom().nextBytes(caso);
        StringBuilder chiave = new StringBuilder("cuffie");
        for (byte x : caso) chiave.append(String.format("%02x", x & 255));
        int st;
        try {
            HttpURLConnection k = (HttpURLConnection) new URL(PC + "/api/voce?veloce=1&modo=invia&chiave=" + chiave).openConnection();
            k.setRequestMethod("POST");
            k.setConnectTimeout(8000);
            k.setReadTimeout(30000);
            k.setUseCaches(false);
            k.setInstanceFollowRedirects(false);
            k.setDoOutput(true);
            k.setFixedLengthStreamingMode(wav.length);
            k.setRequestProperty("Content-Type", "audio/wav");
            k.setRequestProperty("X-Smart-AI", "1");
            try (OutputStream o = k.getOutputStream()) { o.write(wav); }
            st = k.getResponseCode();
            try {
                InputStream in = st >= 400 ? k.getErrorStream() : k.getInputStream();
                if (in != null) { byte[] b = new byte[1024]; while (in.read(b) > 0) { } in.close(); }
            } catch (IOException ignorato) { }
            k.disconnect();
        } catch (IOException e) {
            st = 0;
        }
        Log.i(REGISTRO, wav.length + " B, PC " + st);
        if (st == 200) {
            Tasti.statoBolla(Tasti.STATO_OK);
            avvisa(c, "Mandato a smart-AI", "La risposta arriva nell'app smart-AI.");
        } else {
            Tasti.statoBolla(Tasti.STATO_ERRORE);
            if (st == 0) avvisa(c, "PC non raggiunto", "Tailscale e' acceso sul telefono?");
            else if (st == 403) avvisa(c, "Il PC rifiuta il messaggio", "Serve Tailscale col tuo account sul telefono.");
            else if (st == 429) avvisa(c, "Troppi messaggi aperti", "Concludi quelli in attesa nell'app smart-AI.");
            else avvisa(c, "Messaggio non mandato", "Il PC risponde " + st + ".");
        }
    }

    /** Notifica breve dell'esito e Toast immediato sullo schermo. */
    static void avvisa(final Context c, final String titolo, final String testo) {
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            @Override public void run() {
                try { Toast.makeText(c.getApplicationContext(), titolo, Toast.LENGTH_SHORT).show(); }
                catch (RuntimeException ignorato) { }
            }
        });
        try {
            NotificationManager nm = c.getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CANALE, "Esiti invio", NotificationManager.IMPORTANCE_DEFAULT));
            Notification n = new Notification.Builder(c, CANALE)
                    .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                    .setContentTitle(titolo)
                    .setContentText(testo)
                    .setAutoCancel(true)
                    .setTimeoutAfter(25000)
                    .build();
            nm.notify(NOTIFICA, n);
        } catch (RuntimeException e) {
            Log.w(REGISTRO, "notifica non mostrata");
        }
    }
}
