package app.smartai.telefono;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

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
 * Voce dalle cuffiette Bluetooth (29/12/2026, solo app A). La pressione lunga sulle cuffiette (comando HFP AT+BVRA) arriva
 * come VOICE_COMMAND; anche ASSIST e VOICE_SEARCH_HANDS_FREE aprono questa schermata trasparente. Registra dal microfono
 * delle cuffiette, segnale di inizio e di fine, si ferma alla pressione successiva, a un tocco, dopo 2 secondi di silenzio
 * o a 60 secondi, poi manda il .wav al servizio del PC come un messaggio veloce "parla e invia": POST /api/voce, la stessa
 * rotta della webapp, che finisce in voce.ricevi come l'audio dell'orologio. Niente chiavi: il PC riconosce Andrea dal
 * tailnet (Tailscale acceso sul telefono). La risposta la mostra l'app smart-AI; qui solo una notifica breve.
 * Nessun processo resta acceso: finito l'invio, la schermata si chiude.
 */
public final class Cuffietta extends Activity {
    private static final String PC = "https://nitrov16-andr.tail57d9c1.ts.net:8447";
    private static final int HZ = 16000;
    private static final int FINESTRA = HZ / 10;          // 100 ms di campioni
    private static final long MASSIMO_MS = 60000, SILENZIO_MS = 2000, ATTESA_VOCE_MS = 8000;
    private static final String CANALE = "cuffiette";
    private static final int NOTIFICA = 41;
    private static volatile boolean inCorso;

    private volatile boolean basta, annulla;
    private TextView scritta;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(true);
        if (Variante.v(this)) { finish(); return; }
        float d = getResources().getDisplayMetrics().density;
        scritta = new TextView(this);
        scritta.setTextColor(0xFFF2F4F7);
        scritta.setTextSize(16);
        scritta.setPadding((int) (20 * d), (int) (12 * d), (int) (20 * d), (int) (12 * d));
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xE6101318);
        g.setCornerRadius(24 * d);
        scritta.setBackground(g);
        FrameLayout f = new FrameLayout(this);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        p.bottomMargin = (int) (96 * d);
        f.addView(scritta, p);
        f.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) { basta = true; } });
        setContentView(f);
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) parti();
        else spiega();
    }

    // La prima volta: perche' serve il microfono, poi la domanda di Android.
    private void spiega() {
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Microfono per le cuffiette")
                .setMessage("Con la pressione lunga sulle cuffiette registri un messaggio e lo mandi a smart-AI. "
                        + "Il microfono si usa solo mentre registri.")
                .setPositiveButton("Continua", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface x, int w) {
                        requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, 1);
                    }
                })
                .setNegativeButton("No", new DialogInterface.OnClickListener() {
                    @Override public void onClick(DialogInterface x, int w) { finish(); }
                })
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override public void onCancel(DialogInterface x) { finish(); }
                })
                .show();
    }

    @Override
    public void onRequestPermissionsResult(int codice, String[] permessi, int[] esiti) {
        if (esiti.length > 0 && esiti[0] == PackageManager.PERMISSION_GRANTED) parti();
        else { avvisa("Microfono negato", "Senza microfono le cuffiette non mandano la voce a smart-AI."); finish(); }
    }

    // Una seconda pressione lunga (stessa schermata, singleInstance) o un tasto delle cuffiette: fine della registrazione.
    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        basta = true;
    }

    @Override
    public boolean onKeyDown(int codice, KeyEvent e) {
        if (codice == KeyEvent.KEYCODE_HEADSETHOOK || codice == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                || codice == KeyEvent.KEYCODE_MEDIA_PLAY || codice == KeyEvent.KEYCODE_MEDIA_PAUSE
                || codice == KeyEvent.KEYCODE_VOICE_ASSIST) {
            basta = true;
            return true;
        }
        return super.onKeyDown(codice, e);
    }

    // Indietro: annulla, non manda niente.
    @Override
    public void onBackPressed() {
        annulla = true;
        basta = true;
        super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        basta = true;
        super.onDestroy();
    }

    private void mostra(final String t) {
        runOnUiThread(new Runnable() { @Override public void run() { if (scritta != null) scritta.setText(t); } });
    }

    private void parti() {
        if (inCorso) { finish(); return; }
        inCorso = true;
        mostra("Collego le cuffiette...");
        new Thread(new Runnable() { @Override public void run() { lavora(); } }, "cuffietta").start();
    }

    private void lavora() {
        AudioManager am = getSystemService(AudioManager.class);
        ToneGenerator tono = null;
        byte[] pcm = null;
        try {
            am.setMode(AudioManager.MODE_IN_COMMUNICATION);
            boolean cuffie = collegaCuffie(am);
            try { tono = new ToneGenerator(AudioManager.STREAM_VOICE_CALL, 90); } catch (RuntimeException x) { tono = null; }
            if (tono != null) tono.startTone(ToneGenerator.TONE_PROP_BEEP, 150);
            Thread.sleep(250);
            mostra(cuffie ? "Ascolto. Tocca per finire" : "Ascolto dal telefono. Tocca per finire");
            pcm = registra(am);
            if (tono != null) tono.startTone(ToneGenerator.TONE_PROP_ACK, 200);
            Thread.sleep(350);
        } catch (Exception e) {
            Servizio.scrivi("cuffiette: errore " + e.getClass().getSimpleName());
            pcm = null;
        } finally {
            if (tono != null) tono.release();
            scollegaCuffie(am);
        }
        try {
            if (annulla) Servizio.scrivi("cuffiette: annullato");
            else if (pcm == null) avvisa("Niente da mandare", "Non ho sentito la voce.");
            else {
                mostra("Mando a smart-AI...");
                invia(wav(pcm));
            }
        } finally {
            inCorso = false;
            runOnUiThread(new Runnable() { @Override public void run() { if (!isFinishing()) finish(); } });
        }
    }

    /** true se l'audio passa dalle cuffiette Bluetooth (canale SCO). */
    private boolean collegaCuffie(AudioManager am) throws InterruptedException {
        if (Build.VERSION.SDK_INT >= 31) {
            for (AudioDeviceInfo d : am.getAvailableCommunicationDevices()) {
                if (d.getType() != AudioDeviceInfo.TYPE_BLUETOOTH_SCO) continue;
                if (!am.setCommunicationDevice(d)) return false;
                for (int i = 0; i < 30; i++) {
                    AudioDeviceInfo c = am.getCommunicationDevice();
                    if (c != null && c.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) return true;
                    Thread.sleep(100);
                }
                return true;
            }
            return false;
        }
        if (!am.isBluetoothScoAvailableOffCall()) return false;
        final CountDownLatch su = new CountDownLatch(1);
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) {
                if (i.getIntExtra(AudioManager.EXTRA_SCO_AUDIO_STATE, -1) == AudioManager.SCO_AUDIO_STATE_CONNECTED) su.countDown();
            }
        };
        registerReceiver(r, new IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED));
        try {
            am.startBluetoothSco();
            am.setBluetoothScoOn(true);
            return su.await(4, TimeUnit.SECONDS);
        } finally {
            try { unregisterReceiver(r); } catch (RuntimeException ignorato) { }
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
    private byte[] registra(AudioManager am) {
        int min = AudioRecord.getMinBufferSize(HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord r = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, HZ, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, Math.max(min, HZ * 2));
        try {
            if (r.getState() != AudioRecord.STATE_INITIALIZED) { Servizio.scrivi("cuffiette: microfono non disponibile"); return null; }
            for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
                if (d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) { r.setPreferredDevice(d); break; }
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
                // Soglia della voce: tre volte il fondo piu' basso sentito finora, almeno 400.
                fondo = fondo < 0 ? e : Math.min(fondo, e);
                if (t > 200 && e > Math.max(400, fondo * 3)) { voce = true; ultimaVoce = t; }
                if (voce && t - ultimaVoce >= SILENZIO_MS) break;
                if (!voce && t >= ATTESA_VOCE_MS) break;
                if (t >= MASSIMO_MS) break;
            }
            r.stop();
            return (voce || basta) && out.size() > HZ ? out.toByteArray() : null;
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
            HttpURLConnection c = (HttpURLConnection) new URL(PC + "/api/voce?veloce=1&modo=invia&chiave=" + chiave).openConnection();
            c.setRequestMethod("POST");
            c.setConnectTimeout(8000);
            c.setReadTimeout(30000);
            c.setUseCaches(false);
            c.setInstanceFollowRedirects(false);
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(wav.length);
            c.setRequestProperty("Content-Type", "audio/wav");
            c.setRequestProperty("X-Smart-AI", "1");
            try (OutputStream o = c.getOutputStream()) { o.write(wav); }
            st = c.getResponseCode();
            try {
                InputStream in = st >= 400 ? c.getErrorStream() : c.getInputStream();
                if (in != null) { byte[] b = new byte[1024]; while (in.read(b) > 0) { } in.close(); }
            } catch (IOException ignorato) { }
            c.disconnect();
        } catch (IOException e) {
            st = 0;
        }
        Servizio.scrivi("cuffiette: " + wav.length + " B, PC " + st);
        if (st == 200) avvisa("Mandato a smart-AI", "La risposta arriva nell'app smart-AI.");
        else if (st == 0) avvisa("PC non raggiunto", "Tailscale e' acceso sul telefono?");
        else if (st == 403) avvisa("Il PC rifiuta il messaggio", "Serve Tailscale col tuo account sul telefono.");
        else if (st == 429) avvisa("Troppi messaggi aperti", "Concludi quelli in attesa nell'app smart-AI.");
        else avvisa("Messaggio non mandato", "Il PC risponde " + st + ".");
    }

    private void avvisa(String titolo, String testo) {
        try {
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CANALE, "Voce dalle cuffiette", NotificationManager.IMPORTANCE_LOW));
            Notification n = new Notification.Builder(this, CANALE)
                    .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                    .setContentTitle(titolo)
                    .setContentText(testo)
                    .setAutoCancel(true)
                    .setTimeoutAfter(20000)
                    .build();
            nm.notify(NOTIFICA, n);
        } catch (RuntimeException e) {
            Servizio.scrivi("cuffiette: notifica non mostrata");
        }
    }
}
