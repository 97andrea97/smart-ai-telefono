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
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Schermata unica: stato, registro e quattro pulsanti. */
public final class Principale extends Activity {
    private TextView stato, registro;
    private Button batteria;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable aggiorna = new Runnable() {
        @Override
        public void run() {
            stato.setText("Stato: " + Servizio.stato);
            registro.setText(Servizio.registro());
            boolean libera = getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName());
            batteria.setText(libera ? "Batteria senza limiti: si'" : "Batteria senza limiti");
            h.postDelayed(this, 1000);
        }
    };

    private Button apri(String testo, final String indirizzo) {
        Button b = new Button(this);
        b.setText(testo);
        b.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) {
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(indirizzo))); }
            catch (RuntimeException e) { Servizio.scrivi("nessun browser per aprire " + indirizzo); }
        } });
        return b;
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Servizio.scatolaNera(this);
        final int m = (int) (16 * getResources().getDisplayMetrics().density);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(m, m, m, m);

        TextView titolo = new TextView(this);
        titolo.setTextSize(20);
        String v = "";
        try { v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; } catch (Exception ignorato) { }
        titolo.setText(Variante.titolo(this) + " " + v);
        l.addView(titolo);

        stato = new TextView(this);
        stato.setTextSize(16);
        stato.setPadding(0, m / 2, 0, m / 2);
        l.addView(stato);

        // Solo l'app V (23/12/2026): Vido e la lista della V (spesa e promemoria) si aprono nel browser.
        if (Variante.v(this)) {
            l.addView(apri("Vido", Variante.VIDO));
            l.addView(apri("ToDo", Variante.TODO));
        }

        Button avvia = new Button(this);
        avvia.setText("Avvia");
        avvia.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) {
            Servizio.preferenze(Principale.this).edit().putBoolean("acceso", true).apply();
            if (Servizio.permessi(Principale.this)) Servizio.avvia(Principale.this);
            else requestPermissions(richiesti(), 1);
        } });
        l.addView(avvia);

        Button ferma = new Button(this);
        ferma.setText("Ferma");
        ferma.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) {
            Servizio.preferenze(Principale.this).edit().putBoolean("acceso", false).apply();
            stopService(new Intent(Principale.this, Servizio.class));
        } });
        l.addView(ferma);

        batteria = new Button(this);
        batteria.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) {
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
            } catch (RuntimeException e) {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            }
        } });
        l.addView(batteria);

        Button aggiorna = new Button(this);
        aggiorna.setText("Aggiorna app");
        aggiorna.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) {
            Servizio.scrivi("cerco l'ultima versione...");
            Aggiorna.avvia(Principale.this);
        } });
        // L'app V non ha l'aggiornamento dell'app dal telefono: resta solo ponte, Vido, ToDo e promemoria.
        if (!Variante.v(this)) l.addView(aggiorna);

        registro = new TextView(this);
        registro.setTextSize(12);
        registro.setTypeface(android.graphics.Typeface.MONOSPACE);
        registro.setPadding(0, m, 0, 0);
        ScrollView s = new ScrollView(this);
        s.addView(registro);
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
        if (Servizio.permessi(this)) Servizio.avvia(this);
        else Servizio.scrivi("permessi Bluetooth negati: senza, l'app non trova l'orologio");
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Servizio.preferenze(Principale.this).getBoolean("acceso", false) && Servizio.permessi(this)) Servizio.avvia(this);
        // Solo app V: tornando dalla pagina To do le sveglie dei promemoria seguono subito la lista.
        if (Variante.v(this)) Promemoria.aggiorna(this);
        h.post(aggiorna);
    }

    @Override
    protected void onPause() {
        h.removeCallbacks(aggiorna);
        super.onPause();
    }
}
