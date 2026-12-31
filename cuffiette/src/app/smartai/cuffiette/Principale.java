package app.smartai.cuffiette;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.view.WindowInsets;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

/**
 * Schermata di "smart-AI cuffiette" (29/12/2026): istruzioni, interruttore della Modalita' comandi, un menu per ogni
 * segnale delle cuffiette (salvato subito nelle preferenze) e la prova dei tasti, che mostra cosa mandano le cuffiette.
 */
public final class Principale extends Activity {
    private static final int PER_MODO = 2, PER_PROVA = 3, PER_TASTI = 4;
    private Switch modo, tastino;
    private Button prova, attivaTasti, batteria;
    private TextView esito, statoTasti;
    private float d;

    private final CompoundButton.OnCheckedChangeListener cambiaModo = new CompoundButton.OnCheckedChangeListener() {
        @Override public void onCheckedChanged(CompoundButton b, boolean acceso) {
            if (acceso) chiediPoi(PER_MODO);
            else { Comandi.scegliModo(Principale.this, false); if (!Comandi.inProva()) Ascolto.spegni(Principale.this); }
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        d = getResources().getDisplayMetrics().density;
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        int m = dp(20);
        l.setPadding(m, m, m, m);

        TextView titolo = testo("smart-AI cuffiette (" + versione() + ")", 24);
        titolo.setTypeface(null, android.graphics.Typeface.BOLD);
        l.addView(titolo);
        l.addView(testo("1. Tieni acceso Tailscale sul telefono: senza, il PC non riceve i messaggi.", 15), sotto(12));
        l.addView(testo("2. Per Volume su x2 (anche a schermo bloccato): attiva il servizio \"smart-AI tasto volume\" qui sotto e consenti il microfono.", 15), sotto(6));
        l.addView(testo("3. Per le cuffiette: alla prima pressione lunga scegli smart-AI cuffiette e Sempre; i tasti multimediali usano la Modalita' comandi.", 15), sotto(6));

        statoTasti = testo("", 16);
        statoTasti.setTypeface(null, android.graphics.Typeface.BOLD);
        l.addView(statoTasti, sotto(18));
        attivaTasti = new Button(this);
        attivaTasti.setText("Attiva tasto Volume su x2");
        attivaTasti.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { chiediPoi(PER_TASTI); } });
        l.addView(attivaTasti, sotto(6));
        batteria = new Button(this);
        batteria.setText("Batteria senza limiti");
        batteria.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) { apriBatteria(); } });
        l.addView(batteria, sotto(6));
        tastino = new Switch(this);
        tastino.setText("Tastino microfono flottante");
        tastino.setTextSize(16);
        tastino.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean acceso) {
                Comandi.scegliTastino(Principale.this, acceso);
                Tasti.aggiornaTastino();
            }
        });
        l.addView(tastino, sotto(10));
        l.addView(testo("Volume su x2: un clic solo funziona normale; due clic rapidi avviano la registrazione (riportando il volume com'era) "
                + "e altri due la chiudono e inviano. Con il solo servizio attivo funziona a schermo acceso e sulla schermata di blocco a consumo zero; "
                + "per lo schermo completamente nero spento tieni accesa anche la Modalita' comandi. Su Android 13/14/15, se \"smart-AI tasto volume\" "
                + "e' grigio in Accessibilita': Informazioni app, menu in alto a destra, Consenti impostazioni con limitazioni.", 13), sotto(6));

        modo = new Switch(this);
        modo.setText("Modalita' comandi");
        modo.setTextSize(18);
        l.addView(modo, sotto(20));
        l.addView(testo("Accesa: l'app prende i tasti multimediali delle cuffiette e suona silenzio per tenerli; consuma batteria "
                + "del telefono e delle cuffiette come la musica in riproduzione, e intanto Spotify non riceve i tasti (salvo "
                + "\"Passa il tasto alla musica\"). Una notifica resta finche' e' accesa. Spenta: non resta niente acceso e "
                + "funziona solo la pressione lunga. Dopo il riavvio del telefono si riaccende aprendo l'app.", 13), sotto(6));

        for (int i = 0; i < Comandi.SEGNALI.length; i++) l.addView(riga(Comandi.SEGNALI[i], Comandi.NOMI_SEGNALI[i]), sotto(i == 0 ? 20 : 8));
        l.addView(testo("Molte cuffiette trasformano da sole il doppio tocco in Avanti e il triplo in Indietro: con la prova vedi cosa mandano le tue.", 13), sotto(8));

        prova = new Button(this);
        prova.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View v) {
            if (Comandi.inProva()) fermaProva(); else chiediPoi(PER_PROVA);
        } });
        l.addView(prova, sotto(20));
        esito = testo("", 16);
        l.addView(esito, sotto(8));
        fermaProva();

        ScrollView s = new ScrollView(this);
        s.setClipToPadding(false);
        final int basePad = m;
        final LinearLayout contenuto = l;
        s.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int top = insets.getSystemWindowInsetTop();
                int bottom = insets.getSystemWindowInsetBottom();
                contenuto.setPadding(basePad, basePad + top, basePad, basePad + bottom);
                return insets;
            }
        });
        s.addView(l);
        setContentView(s);
    }

    private String versione() {
        try {
            String v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            return v != null ? v : "?";
        } catch (Exception e) {
            return "?";
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        boolean acceso = Comandi.modo(this);
        modo.setOnCheckedChangeListener(null);
        modo.setChecked(acceso);
        modo.setOnCheckedChangeListener(cambiaModo);
        if (acceso && !Ascolto.acceso) Ascolto.accendi(this);   // per esempio dopo un riavvio del telefono
        boolean tastiOk = Tasti.abilitato(this);
        statoTasti.setText(tastiOk ? "Tasto Volume su x2: attivo" : "Tasto Volume su x2: non attivo");
        attivaTasti.setText(tastiOk ? "Impostazioni Accessibilita'" : "Attiva tasto Volume su x2");
        tastino.setChecked(Comandi.tastino(this));
        PowerManager pm = getSystemService(PowerManager.class);
        boolean libera = pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
        batteria.setVisibility(libera ? View.GONE : View.VISIBLE);
    }

    // La prova finisce quando la schermata non si vede piu' (la schermata trasparente della pressione lunga non la copre).
    @Override
    protected void onStop() {
        if (Comandi.inProva()) fermaProva();
        super.onStop();
    }

    private View riga(final String segnale, String nome) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        r.addView(testo(nome, 15), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2));
        Spinner menu = new Spinner(this);
        ArrayAdapter<String> a = new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, Comandi.NOMI_AZIONI);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        menu.setAdapter(a);
        menu.setSelection(Comandi.indiceAzione(Comandi.azione(this, segnale)), false);
        menu.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                Comandi.scegli(Principale.this, segnale, Comandi.AZIONI[pos]);
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        r.addView(menu, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 3));
        return r;
    }

    /** Chiede microfono e notifiche se mancano, poi accende la modalita' o la prova (anche se Andrea dice no). */
    private void chiediPoi(int cosa) {
        boolean mic = Voce.microfono(this);
        boolean notifiche = Build.VERSION.SDK_INT < 33
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED;
        if (mic && notifiche) { dopoPermessi(cosa); return; }
        requestPermissions(Build.VERSION.SDK_INT >= 33
                ? new String[] {Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}
                : new String[] {Manifest.permission.RECORD_AUDIO}, cosa);
    }

    @Override
    public void onRequestPermissionsResult(int codice, String[] permessi, int[] esiti) { dopoPermessi(codice); }

    private void dopoPermessi(int cosa) {
        if (cosa == PER_MODO) {
            Comandi.scegliModo(this, true);
            if (!Ascolto.acceso) Ascolto.accendi(this);
        } else if (cosa == PER_TASTI) {
            try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
            catch (RuntimeException e) { esito.setText("Apri Impostazioni > Accessibilita' > smart-AI tasto volume."); }
        } else if (cosa == PER_PROVA) {
            Comandi.prova = new Comandi.Prova() { @Override public void ricevuto(final String t) {
                runOnUiThread(new Runnable() { @Override public void run() { esito.setText("Ricevuto: " + t); } });
            } };
            prova.setText("Fine prova");
            esito.setText("Premi Volume su x2, un tasto delle cuffiette o fai la pressione lunga...");
            if (!Ascolto.acceso) Ascolto.accendi(this);
        }
    }

    private void apriBatteria() {
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (RuntimeException e) {
            try { startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)); }
            catch (RuntimeException ignorato) { }
        }
    }

    private void fermaProva() {
        Comandi.prova = null;
        prova.setText("Prova: premi Volume su x2 o un tasto cuffiette");
        if (!Comandi.modo(this) && Ascolto.acceso) Ascolto.spegni(this);
    }

    private TextView testo(String t, int sp) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(sp);
        return v;
    }

    private LinearLayout.LayoutParams sotto(int dpSopra) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(dpSopra);
        return p;
    }

    private int dp(int x) { return (int) (x * d); }
}
