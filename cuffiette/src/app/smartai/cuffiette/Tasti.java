package app.smartai.cuffiette;

import android.accessibilityservice.AccessibilityButtonController;
import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.ImageView;

/**
 * Gesto fisico Volume su x2 (31/12/2026): servizio di accessibilita' minimo (canRetrieveWindowContent=false, non legge
 * mai lo schermo) che filtra solo KEYCODE_VOLUME_UP. Un clic solo passa subito ad Android cosi' il volume resta reattivo
 * e funziona anche tenendo premuto; due clic rapidi entro 450 ms consumano il secondo clic, riportano il volume al
 * valore di prima e lanciano l'azione scelta per "Volume su x2" (di serie: registra e invia a smart-AI).
 * Funziona a schermo acceso e sulla schermata di blocco a consumo zero; per lo schermo completamente spento (nero)
 * subentra il ricevitore di Ascolto quando la Modalita' comandi e' accesa.
 */
public final class Tasti extends AccessibilityService {
    private static final long FINESTRA_MS = 450;

    static final int STATO_PRONTO = 0, STATO_REGISTRA = 1, STATO_INVIA = 2, STATO_OK = 3, STATO_ERRORE = 4;

    static volatile boolean attivo;
    private static Tasti istanza;

    private long primoDownMs, ultimoTastinoMs;
    private boolean consumaUp;
    private int volMediaPrima = -1, volSuoneriaPrima = -1;
    private AccessibilityButtonController.AccessibilityButtonCallback bottoneCb;
    private WindowManager wm;
    private View bolla;
    private GradientDrawable bollaSfondo;
    private WindowManager.LayoutParams bollaLp;
    private final Handler hMain = new Handler(Looper.getMainLooper());
    private final Runnable tornaPronto = new Runnable() { @Override public void run() { coloraBolla(STATO_PRONTO); } };

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        attivo = true;
        istanza = this;
        registraTastino();
        aggiornaBolla();
        Log.i(Voce.REGISTRO, "servizio tasti attivo");
    }

    /** Chiamato da Principale quando Andrea accende o spegne lo switch del tastino microfono flottante. */
    static void aggiornaTastino() {
        final Tasti t = istanza;
        if (t == null) return;
        t.hMain.post(new Runnable() { @Override public void run() { t.aggiornaBolla(); } });
    }

    /** Aggiorna il colore della bolla flottante (chiamabile da qualunque thread, per esempio da Voce). */
    static void statoBolla(final int stato) {
        final Tasti t = istanza;
        if (t == null) return;
        t.hMain.post(new Runnable() { @Override public void run() {
            t.hMain.removeCallbacks(t.tornaPronto);
            t.coloraBolla(stato);
            if (stato == STATO_OK) t.hMain.postDelayed(t.tornaPronto, 1800);
            else if (stato == STATO_ERRORE) t.hMain.postDelayed(t.tornaPronto, 2500);
        } });
    }

    private void coloraBolla(int stato) {
        if (bollaSfondo == null) return;
        int col = 0xCC181D26;
        if (stato == STATO_REGISTRA) col = 0xE6D32F2F;
        else if (stato == STATO_INVIA) col = 0xE61976D2;
        else if (stato == STATO_OK) col = 0xE62E7D32;
        else if (stato == STATO_ERRORE) col = 0xE6E65100;
        bollaSfondo.setColor(col);
    }

    private void aggiornaBolla() {
        if (!Comandi.tastino(this)) { togliBolla(); return; }
        if (bolla != null) return;
        try {
            wm = getSystemService(WindowManager.class);
            if (wm == null) return;
            final float d = getResources().getDisplayMetrics().density;
            int lato = (int) (52 * d);
            int pad = (int) (12 * d);
            ImageView iv = new ImageView(this);
            iv.setImageResource(android.R.drawable.ic_btn_speak_now);
            iv.setColorFilter(0xFFFFFFFF);
            iv.setPadding(pad, pad, pad, pad);
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.OVAL);
            bg.setColor(0xCC181D26);
            bg.setStroke((int) (1.5f * d), 0x80FFFFFF);
            bollaSfondo = bg;
            iv.setBackground(bg);

            bollaLp = new WindowManager.LayoutParams(
                    lato, lato,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT);
            bollaLp.gravity = Gravity.TOP | Gravity.END;
            bollaLp.x = (int) (10 * d);
            bollaLp.y = (int) (260 * d);

            final float soglia = 10 * d;
            iv.setOnTouchListener(new View.OnTouchListener() {
                private float sx, sy;
                private int ox, oy;
                private boolean mosso;
                @Override public boolean onTouch(View v, MotionEvent ev) {
                    int act = ev.getActionMasked();
                    if (act == MotionEvent.ACTION_DOWN) {
                        sx = ev.getRawX(); sy = ev.getRawY();
                        ox = bollaLp.x; oy = bollaLp.y;
                        mosso = false;
                        return true;
                    } else if (act == MotionEvent.ACTION_MOVE) {
                        float dx = ev.getRawX() - sx;
                        float dy = ev.getRawY() - sy;
                        if (Math.abs(dx) > soglia || Math.abs(dy) > soglia) mosso = true;
                        if (mosso && wm != null && bolla != null) {
                            bollaLp.x = Math.max(0, (int) (ox - dx));
                            bollaLp.y = Math.max(0, (int) (oy + dy));
                            try { wm.updateViewLayout(bolla, bollaLp); } catch (RuntimeException ignorato) { }
                        }
                        return true;
                    } else if (act == MotionEvent.ACTION_UP) {
                        if (!mosso) {
                            long ora = SystemClock.elapsedRealtime();
                            if (ora - ultimoTastinoMs >= 500) {
                                ultimoTastinoMs = ora;
                                eseguiTastino();
                            }
                        }
                        return true;
                    }
                    return false;
                }
            });

            wm.addView(iv, bollaLp);
            bolla = iv;
        } catch (RuntimeException e) {
            Log.w(Voce.REGISTRO, "bolla non creata: " + e.getClass().getSimpleName());
        }
    }

    private void togliBolla() {
        hMain.removeCallbacks(tornaPronto);
        if (bolla == null) return;
        try { if (wm != null) wm.removeView(bolla); } catch (RuntimeException ignorato) { }
        bolla = null;
        bollaSfondo = null;
        bollaLp = null;
    }

    private void registraTastino() {
        try {
            AccessibilityButtonController c = getAccessibilityButtonController();
            if (c == null) return;
            bottoneCb = new AccessibilityButtonController.AccessibilityButtonCallback() {
                @Override public void onClicked(AccessibilityButtonController controller) {
                    long ora = SystemClock.elapsedRealtime();
                    if (ora - ultimoTastinoMs < 500) return;
                    ultimoTastinoMs = ora;
                    eseguiTastino();
                }
            };
            c.registerAccessibilityButtonCallback(bottoneCb);
        } catch (RuntimeException e) {
            Log.w(Voce.REGISTRO, "tastino accessibilita' non registrato: " + e.getClass().getSimpleName());
        }
    }

    private void deregistraTastino() {
        if (bottoneCb == null) return;
        try {
            AccessibilityButtonController c = getAccessibilityButtonController();
            if (c != null) c.unregisterAccessibilityButtonCallback(bottoneCb);
        } catch (RuntimeException ignorato) { }
        bottoneCb = null;
    }

    @Override
    public boolean onUnbind(Intent intent) {
        attivo = false;
        if (istanza == this) istanza = null;
        deregistraTastino();
        togliBolla();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        attivo = false;
        if (istanza == this) istanza = null;
        deregistraTastino();
        togliBolla();
        super.onDestroy();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) { }

    @Override
    public void onInterrupt() { }

    /** true se il servizio di accessibilita' risulta attivo (o abilitato nelle impostazioni di Android). */
    static boolean abilitato(Context c) {
        if (attivo) return true;
        try {
            String s = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (s == null) return false;
            String pkg = c.getPackageName();
            return s.contains(pkg + "/" + Tasti.class.getName()) || s.contains(pkg + "/.Tasti");
        } catch (RuntimeException e) {
            return false;
        }
    }

    @Override
    protected boolean onKeyEvent(KeyEvent e) {
        if (e == null || e.getKeyCode() != KeyEvent.KEYCODE_VOLUME_UP) return false;
        if (!Comandi.inProva() && Comandi.NIENTE.equals(Comandi.azione(this, Comandi.VOL_SU_2))) return false;

        int azione = e.getAction();
        if (azione == KeyEvent.ACTION_UP) {
            if (consumaUp) {
                consumaUp = false;
                return true;
            }
            return false;
        }
        if (azione != KeyEvent.ACTION_DOWN) return false;

        // Pressione prolungata: l'utente sta alzando il volume, non e' un doppio clic.
        if (e.getRepeatCount() > 0) {
            primoDownMs = 0;
            return false;
        }

        long ora = SystemClock.elapsedRealtime();
        if (primoDownMs > 0 && (ora - primoDownMs) <= FINESTRA_MS) {
            primoDownMs = 0;
            consumaUp = true;
            ripristinaVolume();
            esegui();
            return true;
        }

        primoDownMs = ora;
        salvaVolume();
        return false;
    }

    private void salvaVolume() {
        try {
            AudioManager am = getSystemService(AudioManager.class);
            if (am == null) return;
            volMediaPrima = am.getStreamVolume(AudioManager.STREAM_MUSIC);
            volSuoneriaPrima = am.getStreamVolume(AudioManager.STREAM_RING);
        } catch (RuntimeException ignorato) { }
    }

    /** Riporta giu' di uno scatto lo stream che il primo clic ha appena alzato, senza mostrare la barra del volume. */
    private void ripristinaVolume() {
        try {
            AudioManager am = getSystemService(AudioManager.class);
            if (am == null) return;
            if (volMediaPrima >= 0 && am.getStreamVolume(AudioManager.STREAM_MUSIC) > volMediaPrima) {
                am.setStreamVolume(AudioManager.STREAM_MUSIC, volMediaPrima, 0);
            } else if (volSuoneriaPrima >= 0 && am.getStreamVolume(AudioManager.STREAM_RING) > volSuoneriaPrima) {
                am.setStreamVolume(AudioManager.STREAM_RING, volSuoneriaPrima, 0);
            }
        } catch (RuntimeException ignorato) { }
        volMediaPrima = -1;
        volSuoneriaPrima = -1;
    }

    private void eseguiTastino() {
        if (Comandi.inProva()) {
            Comandi.vibra(this, false);
            Comandi.segnala("Tastino registratore");
            return;
        }
        avviaOFermaRegistrazione();
    }

    private void avviaOFermaRegistrazione() {
        if (Voce.finisciCorrente()) return;
        Comandi.vibra(this, false);
        if (Ascolto.puoRegistrare()) {
            Ascolto.registraDaEsterno();
            return;
        }
        // Senza servizio microfono gia' acceso, apre Registra sopra la schermata di blocco:
        // Android concede il microfono all'Activity in primo piano anche su Android 14 e 15.
        try {
            Intent i = new Intent(this, Registra.class);
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            i.putExtra(Registra.EXTRA_SEGNALE, Comandi.VOL_SU_2);
            startActivity(i);
        } catch (RuntimeException e) {
            Log.w(Voce.REGISTRO, "apertura Registra fallita: " + e.getClass().getSimpleName());
            Voce.avvisa(this, "Impossibile avviare la registrazione", "Apri smart-AI cuffiette e riprova.");
        }
    }

    private void esegui() {
        if (!Comandi.accettaVolSu2()) return;
        if (Comandi.inProva()) {
            Comandi.vibra(this, false);
            Comandi.segnala("Volume su x2 (tasto fisico)");
            return;
        }
        String a = Comandi.azione(this, Comandi.VOL_SU_2);
        if (Comandi.REGISTRA.equals(a)) {
            avviaOFermaRegistrazione();
        } else if (Comandi.LEGGI.equals(a)) {
            Comandi.vibra(this, false);
            Leggi.avvia(this, null);
        } else if (Comandi.ANNULLA.equals(a)) {
            Comandi.vibra(this, true);
            if (!Voce.annullaCorrente()) Leggi.fermaCorrente();
        } else if (Comandi.MUSICA.equals(a)) {
            Ascolto.allaMusica(this, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
        }
    }
}
