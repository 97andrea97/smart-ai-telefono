package app.smartai.cuffiette;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.graphics.drawable.Icon;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Log;
import android.view.KeyEvent;

/**
 * Modalita' comandi (29/12/2026): servizio in primo piano che tiene una MediaSession attiva, cosi' Android le consegna i
 * tasti multimediali delle cuffiette (Play/Pausa, Avanti, Indietro, tasto del cavo). Android li manda all'app che ha
 * iniziato a suonare per ultima: per restare quella, il servizio suona silenzio di continuo (un secondo ripetuto, senza
 * chiedere il fuoco audio, quindi la musica non si ferma). Costo: telefono e cuffiette restano in riproduzione come con
 * la musica in pausa che suona silenzio; intanto Spotify non riceve i tasti, salvo con "Passa il tasto alla musica".
 * Le pressioni di Play/Pausa entro 600 ms l'una dall'altra si contano (x1, x2, x3). Spento il servizio, non resta niente.
 */
public final class Ascolto extends Service {
    static final String SPEGNI = "app.smartai.cuffiette.SPEGNI";
    private static final String CANALE = "ascolto";
    private static final int NOTIFICA = 42;
    private static final long FINESTRA_MS = 600, RIPRENDI_MS = 1500, FINESTRA_VOL_MS = 800;
    private static final int HZ = 8000;
    private static final String AZIONE_VOLUME = "android.media.VOLUME_CHANGED_ACTION";
    private static final String EXTRA_STREAM = "android.media.EXTRA_VOLUME_STREAM_TYPE";
    private static final String EXTRA_VALORE = "android.media.EXTRA_VOLUME_STREAM_VALUE";
    private static final String EXTRA_PRIMA = "android.media.EXTRA_PREV_VOLUME_STREAM_VALUE";

    static volatile boolean acceso;
    private static Ascolto questo;                  // solo sul filo principale

    private Handler h;
    private MediaSession sessione;
    private AudioTrack silenzio;
    private int conteggio, ultimoTasto;
    private boolean haMicrofono, volumeRegistrato;
    private long primoVolSuMs, ignoraVolFinoMs;
    private int volBase = -1, streamBase = -1;

    static void accendi(Context c) { c.startForegroundService(new Intent(c, Ascolto.class)); }

    static void spegni(Context c) { c.stopService(new Intent(c, Ascolto.class)); }

    /** true se Ascolto e' acceso col tipo microfono: puo' registrare subito senza aprire schermate. */
    static boolean puoRegistrare() {
        Ascolto a = questo;
        return acceso && a != null && a.haMicrofono;
    }

    /** Avvia la registrazione usando il servizio microfono gia' attivo (chiamabile da Tasti). */
    static void registraDaEsterno() {
        final Ascolto a = questo;
        if (a == null) return;
        a.h.post(new Runnable() { @Override public void run() { a.avviaRegistrazione(); } });
    }

    // A schermo completamente spento (nero) Android spesso non consegna i tasti volume al servizio di accessibilita',
    // ma siccome Ascolto suona silenzio su STREAM_MUSIC, Android instrada Volume su a STREAM_MUSIC e trasmette
    // VOLUME_CHANGED_ACTION: cosi' il doppio clic funziona anche col telefono chiuso in tasca.
    private final BroadcastReceiver volumeRec = new BroadcastReceiver() {
        @Override public void onReceive(Context ctx, Intent i) {
            if (i == null || !AZIONE_VOLUME.equals(i.getAction())) return;
            if (!Comandi.inProva() && Comandi.NIENTE.equals(Comandi.azione(Ascolto.this, Comandi.VOL_SU_2))) return;
            PowerManager pm = getSystemService(PowerManager.class);
            // A schermo acceso/bloccato con Tasti attivo ci pensa Tasti (zero doppi scatti).
            if (Tasti.attivo && pm != null && pm.isInteractive()) return;
            int stream = i.getIntExtra(EXTRA_STREAM, -1);
            if (stream != AudioManager.STREAM_MUSIC && stream != AudioManager.STREAM_RING) return;
            long ora = SystemClock.elapsedRealtime();
            if (ora < ignoraVolFinoMs) return;
            int nuovo = i.getIntExtra(EXTRA_VALORE, -1);
            int vecchio = i.getIntExtra(EXTRA_PRIMA, -1);
            AudioManager am = getSystemService(AudioManager.class);
            int max = am != null ? am.getStreamMaxVolume(stream) : -1;
            boolean su = nuovo > vecchio || (max > 0 && nuovo == max && vecchio == max);
            if (!su) { primoVolSuMs = 0; return; }
            if (primoVolSuMs > 0 && stream == streamBase && (ora - primoVolSuMs) <= FINESTRA_VOL_MS) {
                primoVolSuMs = 0;
                ignoraVolFinoMs = ora + 400;
                if (am != null && volBase >= 0) {
                    try { am.setStreamVolume(stream, volBase, 0); } catch (RuntimeException ignorato) { }
                }
                volBase = -1;
                streamBase = -1;
                if (!Comandi.accettaVolSu2()) return;
                if (!Voce.inCorso()) Comandi.vibra(Ascolto.this, false);
                segnale(Comandi.VOL_SU_2, KeyEvent.KEYCODE_VOLUME_UP);
            } else {
                primoVolSuMs = ora;
                volBase = vecchio;
                streamBase = stream;
            }
        }
    };

    private final Runnable conta = new Runnable() { @Override public void run() {
        int n = conteggio;
        conteggio = 0;
        if (n > 0) segnale(n == 1 ? Comandi.PP1 : n == 2 ? Comandi.PP2 : Comandi.PP3, ultimoTasto);
    } };

    private final Runnable riprendi = new Runnable() { @Override public void run() { inPausaMusica = false; tieni(); battito.run(); } };

    // Priorita' sui tasti (30/12/2026, Andrea: con Spotify acceso il tasto Avanti cambia canzone). Android da' i tasti alla
    // sessione che per ultima e' passata a "in riproduzione": quando Spotify cambia canzone o riparte, ci supera. Ogni 1,2
    // secondi questa sessione passa da pausa a riproduzione, cosi' torna in cima; fra due battiti il tasto puo' sbagliare
    // destinatario solo per un istante. Durante "Passa il tasto alla musica" il battito sta fermo.
    private static final long BATTITO_MS = 1200;
    private boolean inPausaMusica;
    private final Runnable battito = new Runnable() { @Override public void run() {
        if (sessione == null) return;
        if (!inPausaMusica) rinforza();
        h.removeCallbacks(this);
        h.postDelayed(this, BATTITO_MS);
    } };

    private void rinforza() {
        try {
            long azioni = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                    | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS;
            sessione.setPlaybackState(new PlaybackState.Builder().setActions(azioni).setState(PlaybackState.STATE_PAUSED, 0, 0f).build());
            sessione.setPlaybackState(new PlaybackState.Builder().setActions(azioni).setState(PlaybackState.STATE_PLAYING, 0, 1f).build());
            sessione.setActive(true);
            // Android da' i tasti all'app il cui AUDIO e' partito per ultimo, non solo alla sessione piu' recente: per questo
            // anche il silenzio si ferma e riparte a ogni battito (30/12/2026, la prima versione con la sola sessione non bastava).
            if (silenzio != null) {
                if (silenzio.getPlayState() == AudioTrack.PLAYSTATE_PLAYING) silenzio.pause();
                silenzio.play();
            }
        } catch (RuntimeException e) {
            Log.w(Voce.REGISTRO, "battito non riuscito: " + e.getClass().getSimpleName());
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        h = new Handler(Looper.getMainLooper());
        primoPiano();
        acceso = true;
        questo = this;
        silenzio = creaSilenzio();
        sessione = new MediaSession(this, "smart-AI cuffiette");
        sessione.setCallback(new MediaSession.Callback() {
            @Override public boolean onMediaButtonEvent(Intent i) {
                KeyEvent e = i.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                if (e == null) return false;
                if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) tasto(e.getKeyCode());
                return true;
            }
            // Chi comanda senza tasti (per esempio un orologio o la barra delle notifiche) arriva qui.
            @Override public void onPlay() { tasto(KeyEvent.KEYCODE_MEDIA_PLAY); }
            @Override public void onPause() { tasto(KeyEvent.KEYCODE_MEDIA_PAUSE); }
            @Override public void onSkipToNext() { tasto(KeyEvent.KEYCODE_MEDIA_NEXT); }
            @Override public void onSkipToPrevious() { tasto(KeyEvent.KEYCODE_MEDIA_PREVIOUS); }
        }, h);
        sessione.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS)
                .setState(PlaybackState.STATE_PLAYING, 0, 1f)
                .build());
        tieni();
        battito.run();
        registraVolume();
    }

    private void registraVolume() {
        try {
            IntentFilter f = new IntentFilter(AZIONE_VOLUME);
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(volumeRec, f, Context.RECEIVER_EXPORTED);
            else registerReceiver(volumeRec, f);
            volumeRegistrato = true;
        } catch (RuntimeException e) {
            Log.w(Voce.REGISTRO, "ricevitore volume non registrato: " + e.getClass().getSimpleName());
        }
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && SPEGNI.equals(i.getAction())) {
            Comandi.scegliModo(this, false);
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        acceso = false;
        haMicrofono = false;
        if (questo == this) questo = null;
        if (volumeRegistrato) {
            volumeRegistrato = false;
            try { unregisterReceiver(volumeRec); } catch (RuntimeException ignorato) { }
        }
        h.removeCallbacksAndMessages(null);
        if (sessione != null) { sessione.setActive(false); sessione.release(); sessione = null; }
        if (silenzio != null) { try { silenzio.stop(); } catch (RuntimeException ignorato) { } silenzio.release(); silenzio = null; }
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent i) { return null; }

    /** Silenzio suonato e sessione attiva: i tasti tornano a questa app. */
    private void tieni() {
        if (sessione == null) return;
        try { if (silenzio != null) silenzio.play(); } catch (RuntimeException e) { Log.w(Voce.REGISTRO, "silenzio non suonato"); }
        sessione.setActive(true);
    }

    private static AudioTrack creaSilenzio() {
        try {
            AudioTrack t = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(HZ).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(HZ * 2)
                    .build();
            // Campione impercettibile (-90 dB, 20 Hz) per impedire al mixer audio di sospendere lo stream come silenzio vuoto.
            short[] buf = new short[HZ];
            for (int i = 0; i < HZ; i += 400) {
                buf[i] = 1;
                if (i + 200 < HZ) buf[i + 200] = -1;
            }
            t.write(buf, 0, HZ);
            t.setLoopPoints(0, HZ, -1);
            return t;
        } catch (RuntimeException e) {
            Log.w(Voce.REGISTRO, "silenzio non creato");
            return null;
        }
    }

    private void tasto(int k) {
        switch (k) {
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_PLAY:
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
            case KeyEvent.KEYCODE_HEADSETHOOK:
                conteggio++;
                ultimoTasto = k;
                h.removeCallbacks(conta);
                if (conteggio >= 3) conta.run(); else h.postDelayed(conta, FINESTRA_MS);
                break;
            case KeyEvent.KEYCODE_MEDIA_NEXT:
                segnale(Comandi.AVANTI, k);
                break;
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
                segnale(Comandi.INDIETRO, k);
                break;
            default:
                if (Comandi.inProva()) Comandi.segnala("Tasto non usato: " + KeyEvent.keyCodeToString(k));
        }
    }

    private void segnale(String s, int k) {
        if (Comandi.inProva()) { Comandi.segnala(Comandi.nome(s) + " (" + KeyEvent.keyCodeToString(k) + ")"); return; }
        String a = Comandi.azione(this, s);
        if (Comandi.REGISTRA.equals(a)) {
            if (!Voce.finisciCorrente()) avviaRegistrazione();
        } else if (Comandi.LEGGI.equals(a)) {
            Leggi.avvia(this, null);
        } else if (Comandi.ANNULLA.equals(a)) {
            if (!Voce.annullaCorrente()) Leggi.fermaCorrente();
        } else if (Comandi.MUSICA.equals(a)) {
            allaMusica(this, k);
        }
    }

    private void avviaRegistrazione() {
        Voce.avvia(this, new Voce.Stato() { @Override public void mostra(final String t) {
            h.post(new Runnable() { @Override public void run() { aggiornaNotifica(t); } });
        } }, new Runnable() { @Override public void run() {
            h.post(new Runnable() { @Override public void run() { aggiornaNotifica(null); } });
        } });
    }

    /**
     * Passa il tasto all'app della musica: la sessione si fa da parte e il silenzio si ferma, il tasto va ad Android
     * (che lo da' all'app che suonava prima, per esempio Spotify), poi dopo 1,5 secondi la sessione riprende i tasti.
     */
    static void allaMusica(Context c, int k) {
        if (k == KeyEvent.KEYCODE_HEADSETHOOK) k = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
        Ascolto a = questo;
        if (a != null && a.sessione != null) {
            a.h.removeCallbacks(a.riprendi);
            a.h.removeCallbacks(a.battito);
            a.inPausaMusica = true;
            a.sessione.setActive(false);
            try { if (a.silenzio != null) a.silenzio.pause(); } catch (RuntimeException ignorato) { }
            a.h.postDelayed(a.riprendi, RIPRENDI_MS);
        }
        AudioManager am = c.getSystemService(AudioManager.class);
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, k));
        am.dispatchMediaKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, k));
    }

    private Notification notifica(String testo) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CANALE, "Modalita' comandi", NotificationManager.IMPORTANCE_LOW));
        int f = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent apri = PendingIntent.getActivity(this, 0, new Intent(this, Principale.class), f);
        PendingIntent spegni = PendingIntent.getService(this, 1, new Intent(this, Ascolto.class).setAction(SPEGNI), f);
        return new Notification.Builder(this, CANALE)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("smart-AI cuffiette ascolta i tasti")
                .setContentText(testo != null ? testo : "Modalita' comandi accesa. Tocca per cambiare i comandi.")
                .setContentIntent(apri)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(
                        Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), "Spegni", spegni).build())
                .build();
    }

    private void aggiornaNotifica(String testo) {
        if (!acceso) return;
        getSystemService(NotificationManager.class).notify(NOTIFICA, notifica(testo));
    }

    // Tipo microfono solo se il permesso c'e': serve a registrare a schermo spento; si puo' chiedere solo ora, con
    // l'app in primo piano (Android 14). Se Android lo rifiuta, resta la sola musica: il gesto assistente registra comunque.
    private void primoPiano() {
        Notification n = notifica(null);
        if (Build.VERSION.SDK_INT >= 30) {
            int tipo = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK;
            if (Voce.microfono(this)) {
                try { startForeground(NOTIFICA, n, tipo | ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE); haMicrofono = true; return; }
                catch (RuntimeException e) { Log.w(Voce.REGISTRO, "servizio senza microfono: " + e.getClass().getSimpleName()); }
            }
            startForeground(NOTIFICA, n, tipo);
        } else if (Build.VERSION.SDK_INT >= 29) {
            haMicrofono = Voce.microfono(this);
            startForeground(NOTIFICA, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK);
        } else {
            haMicrofono = Voce.microfono(this);
            startForeground(NOTIFICA, n);
        }
    }
}
