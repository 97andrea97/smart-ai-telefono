package app.smartai.cuffiette;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * Gesto assistente delle cuffiette (29/12/2026): la pressione lunga (comando HFP AT+BVRA) arriva come VOICE_COMMAND;
 * anche ASSIST e VOICE_SEARCH_HANDS_FREE aprono questa schermata trasparente, che esegue l'azione scelta per
 * "Gesto assistente" (di serie: registra e manda a smart-AI). Funziona sempre, anche a Modalita' comandi spenta.
 * Durante la registrazione: un tocco o un'altra pressione lunga la chiude e la manda, Indietro la annulla.
 * Finito, la schermata si chiude e non resta niente acceso.
 */
public final class Registra extends Activity {
    static final String EXTRA_SEGNALE = "segnale";

    private TextView scritta;
    private Voce mia;
    private boolean legge;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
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
        f.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) { tocco(); } });
        setContentView(f);
        gesto();
    }

    // Una seconda pressione lunga mentre la schermata e' aperta (singleInstance).
    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (Comandi.inProva()) { Comandi.segnala("Gesto assistente (" + i.getAction() + ")"); return; }
        tocco();
    }

    private void gesto() {
        String s = getIntent() != null ? getIntent().getStringExtra(EXTRA_SEGNALE) : null;
        if (s == null) s = Comandi.ASSISTENTE;
        if (Comandi.inProva()) {
            Comandi.segnala(Comandi.nome(s) + " (" + getIntent().getAction() + ")");
            finish();
            return;
        }
        String a = Comandi.azione(this, s);
        if (Comandi.REGISTRA.equals(a)) {
            if (Voce.finisciCorrente()) { finish(); return; }   // registrazione gia' in corso (da Ascolto): la chiude
            if (Voce.microfono(this)) parti(); else spiega();
        } else if (Comandi.LEGGI.equals(a)) {
            legge = true;
            mostra("Leggo l'ultima risposta. Tocca per fermare");
            Leggi.avvia(this, new Runnable() { @Override public void run() { if (!isFinishing()) finish(); } });
        } else if (Comandi.ANNULLA.equals(a)) {
            if (!Voce.annullaCorrente()) Leggi.fermaCorrente();
            finish();
        } else if (Comandi.MUSICA.equals(a)) {
            Ascolto.allaMusica(this, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
            finish();
        } else {
            finish();
        }
    }

    private void tocco() {
        if (legge) Leggi.fermaCorrente();
        else if (mia != null) mia.finisci();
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
        if (Voce.microfono(this)) parti();
        else { Voce.avvisa(this, "Microfono negato", "Senza microfono le cuffiette non mandano la voce a smart-AI."); finish(); }
    }

    private void parti() {
        mia = Voce.avvia(this, new Voce.Stato() { @Override public void mostra(String t) { Registra.this.mostra(t); } },
                new Runnable() { @Override public void run() {
                    runOnUiThread(new Runnable() { @Override public void run() { if (!isFinishing()) finish(); } });
                } });
        if (mia == null) finish();
    }

    // Un tasto delle cuffiette che arriva alla schermata (a Modalita' comandi spenta): fine della registrazione.
    @Override
    public boolean onKeyDown(int codice, KeyEvent e) {
        if (codice == KeyEvent.KEYCODE_HEADSETHOOK || codice == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                || codice == KeyEvent.KEYCODE_MEDIA_PLAY || codice == KeyEvent.KEYCODE_MEDIA_PAUSE
                || codice == KeyEvent.KEYCODE_VOICE_ASSIST) {
            tocco();
            return true;
        }
        return super.onKeyDown(codice, e);
    }

    // Indietro: annulla, non manda niente.
    @Override
    public void onBackPressed() {
        if (mia != null) mia.annulla();
        if (legge) Leggi.fermaCorrente();
        super.onBackPressed();
    }

    // La schermata chiusa da Android a meta' registrazione: manda quel che c'e', come prima.
    @Override
    protected void onDestroy() {
        if (mia != null) mia.finisci();
        super.onDestroy();
    }

    private void mostra(final String t) {
        runOnUiThread(new Runnable() { @Override public void run() { if (scritta != null) scritta.setText(t); } });
    }
}
