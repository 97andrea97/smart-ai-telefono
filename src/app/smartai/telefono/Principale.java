package app.smartai.telefono;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Schermata unica, scura e a riquadri (23/12/2026, Andrea: "perche' e' cosi' brutto il design?"):
 * in alto lo stato dell'orologio con un pallino colorato, poi i riquadri grandi (Vido e ToDo nella V),
 * un solo interruttore Avvia/Ferma, l'avviso batteria solo finche' serve, il registro nascosto sotto "Dettagli".
 * Nessuna risorsa: tutto nel codice (costruisci.sh non usa Gradle).
 */
public final class Principale extends Activity {
    private static final int SFONDO = 0xFF101318, RIQUADRO = 0xFF1B2029, TESTO = 0xFFF2F4F7, TENUE = 0xFF8B95A5;
    private static final int BLU = 0xFF3B82F6, VERDE = 0xFF22C55E, GIALLO = 0xFFF59E0B, ROSSO = 0xFFEF4444;
    private TextView stato, registro, interruttore;
    private View pallino, batteria, motore;
    private float d;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable aggiorna = new Runnable() {
        @Override
        public void run() {
            String s = Servizio.stato;
            boolean acceso = Servizio.preferenze(Principale.this).getBoolean("acceso", false);
            stato.setText(maiuscola(s));
            pallino.setBackground(forma(colore(s), 50));
            interruttore.setText(acceso ? "Ferma il collegamento" : "Avvia il collegamento");
            interruttore.setBackground(acceso ? bordo(TENUE) : forma(BLU, 14));
            registro.setText(Servizio.registro());
            boolean libera = getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName());
            batteria.setVisibility(libera ? View.GONE : View.VISIBLE);
            h.postDelayed(this, 1000);
        }
    };

    private static String maiuscola(String s) { return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1); }

    private static int colore(String s) {
        if (s.equals("collegato")) return VERDE;
        if (s.equals("spento") || s.contains("permessi") || s.contains("Bluetooth spento")) return ROSSO;
        return GIALLO;
    }

    private int px(float dp) { return (int) (dp * d); }

    private GradientDrawable forma(int c, float raggio) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(c);
        g.setCornerRadius(px(raggio));
        return g;
    }

    private GradientDrawable bordo(int c) {
        GradientDrawable g = forma(0x00000000, 14);
        g.setStroke(px(1.5f), c);
        return g;
    }

    private TextView testo(String t, float dimensione, int c, boolean grassetto) {
        TextView v = new TextView(this);
        v.setText(t);
        v.setTextSize(dimensione);
        v.setTextColor(c);
        if (grassetto) v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return v;
    }

    private LinearLayout.LayoutParams sotto(float dp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.topMargin = px(dp);
        return p;
    }

    /** Riquadro grande colorato: icona a sinistra, titolo e riga di spiegazione, apre la pagina nel browser. */
    private View riquadro(View icona, String titolo, String spiegazione, int c, final String indirizzo) {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(px(16), px(16), px(20), px(16));
        r.setBackground(forma(c, 18));
        r.addView(icona, new LinearLayout.LayoutParams(px(64), px(64)));
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setPadding(px(16), 0, 0, 0);
        t.addView(testo(titolo, 22, 0xFFFFFFFF, true));
        t.addView(testo(spiegazione, 14, 0xD9FFFFFF, false));
        r.addView(t);
        r.setClickable(true);
        r.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(indirizzo))); }
            catch (RuntimeException e) { Servizio.scrivi("nessun browser per aprire " + indirizzo); }
        } });
        return r;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setStatusBarColor(SFONDO);
        getWindow().setNavigationBarColor(SFONDO);
        Servizio.scatolaNera(this);
        d = getResources().getDisplayMetrics().density;
        final int m = px(20);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackgroundColor(SFONDO);
        l.setPadding(m, m, m, m);

        String v = "";
        try { v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignorato) { }
        l.addView(testo(Variante.titolo(this), 28, TESTO, true));
        l.addView(testo("versione " + v, 12, TENUE, false));

        // Stato dell'orologio: pallino verde collegato, giallo in corso, rosso spento.
        LinearLayout riga = new LinearLayout(this);
        riga.setGravity(Gravity.CENTER_VERTICAL);
        riga.setPadding(px(16), px(14), px(16), px(14));
        riga.setBackground(forma(RIQUADRO, 14));
        pallino = new View(this);
        riga.addView(pallino, new LinearLayout.LayoutParams(px(12), px(12)));
        LinearLayout colonna = new LinearLayout(this);
        colonna.setOrientation(LinearLayout.VERTICAL);
        colonna.setPadding(px(14), 0, 0, 0);
        colonna.addView(testo("Orologio", 12, TENUE, false));
        stato = testo("", 17, TESTO, true);
        colonna.addView(stato);
        riga.addView(colonna);
        l.addView(riga, sotto(20));

        // Solo l'app V (23/12/2026): Vido e la lista della V (spesa e promemoria) si aprono nel browser.
        if (Variante.v(this)) {
            l.addView(riquadro(Icone.vido(this), "Vido", "Parla con l'esperto di gestione", BLU, Variante.VIDO), sotto(16));
            l.addView(riquadro(Icone.lista(this), "Cose da fare", "Lista, spesa e promemoria", 0xFF16A34A, Variante.TODO), sotto(12));
        }

        // Un solo interruttore al posto di Avvia e Ferma.
        interruttore = testo("", 16, TESTO, true);
        interruttore.setGravity(Gravity.CENTER);
        interruttore.setPadding(0, px(14), 0, px(14));
        interruttore.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) {
            boolean acceso = Servizio.preferenze(Principale.this).getBoolean("acceso", false);
            Servizio.preferenze(Principale.this).edit().putBoolean("acceso", !acceso).apply();
            if (acceso) stopService(new Intent(Principale.this, Servizio.class));
            else if (Servizio.permessi(Principale.this)) Servizio.avvia(Principale.this);
            else requestPermissions(richiesti(), 1);
            h.removeCallbacks(aggiorna);
            h.post(aggiorna);
        } });
        l.addView(interruttore, sotto(16));
        // Solo app A (29/12/2026): la voce dalle cuffiette Bluetooth (Cuffietta.java).
        if (!Variante.v(this)) l.addView(testo("Cuffiette: alla prima pressione lunga scegli smart-ai telefono e Sempre", 13, TENUE, false), sotto(12));

        // Avviso batteria: compare solo finche' Android puo' chiudere l'app a schermo spento.
        LinearLayout avviso = new LinearLayout(this);
        avviso.setOrientation(LinearLayout.VERTICAL);
        avviso.setPadding(px(16), px(14), px(16), px(14));
        avviso.setBackground(forma(0xFF3A2A0C, 14));
        avviso.addView(testo("Tocca per togliere il risparmio batteria", 15, GIALLO, true));
        avviso.addView(testo("Senza, a schermo spento Android chiude il Bluetooth e l'orologio passa alla wifi.", 13, 0xFFE8D5B0, false));
        avviso.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) {
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
            } catch (RuntimeException e) {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            }
        } });
        batteria = avviso;
        l.addView(avviso, sotto(12));

        TextView aggiorna = testo("Aggiorna app", 16, TESTO, true);
        aggiorna.setGravity(Gravity.CENTER);
        aggiorna.setPadding(0, px(14), 0, px(14));
        aggiorna.setBackground(bordo(TENUE));
        aggiorna.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) {
            Servizio.scrivi("cerco l'ultima versione...");
            Aggiorna.avvia(Principale.this);
        } });
        // L'app V non ha l'aggiornamento dell'app dal telefono: resta solo ponte, Vido, ToDo e promemoria.
        if (!Variante.v(this)) l.addView(aggiorna, sotto(12));
        // Solo app V (25/12/2026): il motore nel telefono, spento di serie (Motore.java).
        if (Variante.v(this)) { motore = Impostazioni.vista(this, d); l.addView(motore, sotto(8)); }

        // Registro tecnico: nascosto, si apre toccando "Dettagli".
        final TextView dettagli = testo("Dettagli", 13, TENUE, false);
        dettagli.setPadding(0, px(20), 0, px(6));
        l.addView(dettagli);
        registro = testo("", 11, TENUE, false);
        registro.setTypeface(Typeface.MONOSPACE);
        final ScrollView s = new ScrollView(this);
        s.addView(registro);
        s.setVisibility(View.GONE);
        dettagli.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) {
            boolean aperto = s.getVisibility() == View.VISIBLE;
            s.setVisibility(aperto ? View.GONE : View.VISIBLE);
            dettagli.setText(aperto ? "Dettagli" : "Nascondi dettagli");
        } });
        l.addView(s, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // Da Android 15 la schermata va sotto la barra di stato: il margine tiene conto delle barre di sistema.
        l.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets i) {
                v.setPadding(m + i.getSystemWindowInsetLeft(), m + i.getSystemWindowInsetTop(),
                        m + i.getSystemWindowInsetRight(), m + i.getSystemWindowInsetBottom());
                return i;
            }
        });
        setContentView(l);
    }

    private static String[] richiesti() {
        List<String> p = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 31) {
            p.add(Manifest.permission.BLUETOOTH_SCAN);
            p.add(Manifest.permission.BLUETOOTH_CONNECT);
        } else {
            p.add(Manifest.permission.ACCESS_FINE_LOCATION);
        }
        if (Build.VERSION.SDK_INT >= 33) p.add(Manifest.permission.POST_NOTIFICATIONS);
        return p.toArray(new String[0]);
    }

    @Override
    public void onRequestPermissionsResult(int codice, String[] permessi, int[] esiti) {
        if (codice == 2) { Impostazioni.rinfresca(motore); return; } // calendario del motore nel telefono
        if (Servizio.permessi(this)) Servizio.avvia(this);
        else Servizio.scrivi("permessi Bluetooth negati: senza, l'app non trova l'orologio");
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Servizio.preferenze(Principale.this).getBoolean("acceso", false) && Servizio.permessi(this)) Servizio.avvia(this);
        // Solo app V: tornando dalla pagina To do le sveglie dei promemoria seguono subito la lista.
        if (Variante.v(this)) Promemoria.aggiorna(this);
        // Solo app V: all'apertura la lista si allinea con la webapp, se indirizzo e token ci sono e c'e' rete.
        if (Variante.v(this)) Sincronizza.avvia(this);
        Impostazioni.rinfresca(motore);
        h.post(aggiorna);
    }

    @Override
    protected void onPause() {
        h.removeCallbacks(aggiorna);
        super.onPause();
    }
}
