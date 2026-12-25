package app.smartai.telefono;

import android.Manifest;
import android.app.Activity;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Solo app V (25/12/2026): le impostazioni del motore nel telefono, chiuse sotto una riga. Interruttore (spento di serie),
 * chiave Gemini in un campo password (salvata cifrata, Cassaforte.java; il campo si svuota dopo il salvataggio e non si
 * rilegge mai), abbinamento dell'orologio col cavo (Abbinamento.java), nome del modello, ricerca Google, calendario,
 * indirizzo e token della webapp della lista (Sincronizza.java).
 */
final class Impostazioni {
    private Impostazioni() { }

    private static final int RIQUADRO = 0xFF1B2029, TESTO = 0xFFF2F4F7, TENUE = 0xFF8B95A5, BLU = 0xFF3B82F6;

    static View vista(final Activity a, final float d) {
        final LinearLayout fuori = new LinearLayout(a);
        fuori.setOrientation(LinearLayout.VERTICAL);
        final TextView titolo = testo(a, "Motore nel telefono", 16, TESTO);
        titolo.setPadding(0, px(d, 14), 0, px(d, 6));
        fuori.addView(titolo);

        final LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(px(d, 14), px(d, 12), px(d, 14), px(d, 12));
        GradientDrawable g = new GradientDrawable();
        g.setColor(RIQUADRO);
        g.setCornerRadius(px(d, 14));
        l.setBackground(g);
        l.setVisibility(View.GONE);
        fuori.addView(l);
        titolo.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) {
            l.setVisibility(l.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
        } });

        final TextView riassunto = testo(a, "", 13, TENUE);
        final TextView acceso = bottone(a, d, "");
        final Runnable rinfresca = new Runnable() { @Override public void run() {
            boolean on = Servizio.preferenze(a).getBoolean(Motore.ACCESO, false);
            acceso.setText(on ? "Acceso: la V risponde dal telefono (tocca per spegnere)" : "Spento: la V passa dal PC (tocca per accendere)");
            riassunto.setText(Motore.riassunto(a) + "\nChiave Gemini: " + (Cassaforte.ha(a, Cassaforte.GEMINI) ? "salvata" : "manca"));
        } };
        acceso.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) {
            boolean on = Servizio.preferenze(a).getBoolean(Motore.ACCESO, false);
            Servizio.preferenze(a).edit().putBoolean(Motore.ACCESO, !on).apply();
            Servizio.scrivi("motore nel telefono " + (on ? "spento" : "acceso"));
            Promemoria.aggiorna(a);
            rinfresca.run();
        } });
        l.addView(acceso);
        l.addView(riassunto);

        l.addView(segreto(a, d, "Chiave Gemini", Cassaforte.GEMINI, rinfresca));

        // Abbinamento col cavo (Abbinamento.java): il gesto di sblocco come numeri dei punti, 1 2 3 in alto, 7 8 9 in basso.
        final EditText gesto = campo(a, "Gesto di sblocco (punti 1-9: 123 in alto, 789 in basso)", true);
        gesto.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        l.addView(gesto);
        final TextView abbina = bottone(a, d, "Abbina l'orologio (col cavo USB)");
        abbina.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) {
            final String g = gesto.getText().toString().trim();
            abbina.setEnabled(false);
            abbina.setText("Abbinamento in corso...");
            new Thread(new Runnable() { @Override public void run() {
                final String esito = Abbinamento.abbina(a.getApplicationContext(), g);
                Servizio.scrivi("motore: " + esito);
                a.runOnUiThread(new Runnable() { @Override public void run() {
                    if (esito.startsWith("Orologio abbinato")) gesto.setText("");
                    abbina.setEnabled(true);
                    abbina.setText("Abbina l'orologio (col cavo USB)");
                    gesto.setHint(esito);
                    rinfresca.run();
                } });
            } }).start();
        } });
        l.addView(abbina);

        final EditText modello = campo(a, "Modello Gemini", false);
        modello.setText(Servizio.preferenze(a).getString(Gemini.MODELLO, Gemini.MODELLO_DI_SERIE));
        l.addView(modello);
        TextView salvaModello = bottone(a, d, "Salva modello");
        salvaModello.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) {
            String m = modello.getText().toString().trim();
            Servizio.preferenze(a).edit().putString(Gemini.MODELLO, m.isEmpty() ? Gemini.MODELLO_DI_SERIE : m).apply();
            Servizio.scrivi("motore: modello " + (m.isEmpty() ? Gemini.MODELLO_DI_SERIE : m));
        } });
        l.addView(salvaModello);

        final TextView cerca = bottone(a, d, "");
        final Runnable testoCerca = new Runnable() { @Override public void run() {
            cerca.setText("Ricerca Google: " + (Servizio.preferenze(a).getBoolean(Gemini.CERCA, false) ? "si'" : "no"));
        } };
        cerca.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) {
            boolean on = Servizio.preferenze(a).getBoolean(Gemini.CERCA, false);
            Servizio.preferenze(a).edit().putBoolean(Gemini.CERCA, !on).apply();
            testoCerca.run();
        } });
        testoCerca.run();
        l.addView(cerca);

        // Calendario: prima il permesso, poi a ogni tocco il calendario dopo (tutti, poi uno per uno).
        final TextView cal = bottone(a, d, "");
        final Runnable testoCal = new Runnable() { @Override public void run() {
            if (!Calendario.permesso(a)) { cal.setText("Consenti il calendario"); return; }
            long s = Servizio.preferenze(a).getLong(Calendario.SCELTO, -1);
            String nome = "tutti";
            JSONArray c = Calendario.calendari(a);
            for (int k = 0; k < c.length(); k++) {
                JSONObject o = c.optJSONObject(k);
                if (o.optLong("id") == s) nome = o.optString("nome") + " (" + o.optString("account") + ")";
            }
            cal.setText("Calendario: " + nome + " (tocca per cambiare)");
        } };
        cal.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) {
            if (!Calendario.permesso(a)) { a.requestPermissions(new String[] {Manifest.permission.READ_CALENDAR}, 2); return; }
            JSONArray c = Calendario.calendari(a);
            long s = Servizio.preferenze(a).getLong(Calendario.SCELTO, -1), dopo = -1;
            int i = -1;
            for (int k = 0; k < c.length(); k++) if (c.optJSONObject(k).optLong("id") == s) i = k;
            if (i + 1 < c.length()) dopo = c.optJSONObject(i + 1).optLong("id");
            Servizio.preferenze(a).edit().putLong(Calendario.SCELTO, dopo).apply();
            testoCal.run();
        } });
        l.addView(cal);

        // Webapp v-lista (Sincronizza.java): indirizzo in chiaro, token nella Cassaforte.
        final TextView webapp = testo(a, "", 13, TENUE);
        webapp.setPadding(0, px(d, 10), 0, 0);
        final Runnable testoWebapp = new Runnable() { @Override public void run() {
            String ind = Servizio.preferenze(a).getString(Sincronizza.INDIRIZZO, "");
            webapp.setText("Webapp: " + (ind.isEmpty() ? "indirizzo mancante" : ind) + "\nToken del dispositivo: "
                    + (Cassaforte.ha(a, Cassaforte.WEBAPP) ? "salvato" : "manca") + "\n"
                    + Servizio.preferenze(a).getString(Sincronizza.ESITO, "Mai sincronizzata"));
        } };
        l.addView(webapp);
        final EditText indirizzo = campo(a, "Indirizzo della webapp (https://...)", false);
        indirizzo.setText(Servizio.preferenze(a).getString(Sincronizza.INDIRIZZO, ""));
        l.addView(indirizzo);
        TextView salvaIndirizzo = bottone(a, d, "Salva indirizzo");
        salvaIndirizzo.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) {
            String s = Sincronizza.pulisci(indirizzo.getText().toString());
            if (s.isEmpty() && !indirizzo.getText().toString().trim().isEmpty()) { indirizzo.setError("Serve un indirizzo https://"); return; }
            indirizzo.setText(s);
            Servizio.preferenze(a).edit().putString(Sincronizza.INDIRIZZO, s).apply();
            testoWebapp.run();
        } });
        l.addView(salvaIndirizzo);
        l.addView(segreto(a, d, "Token del dispositivo", Cassaforte.WEBAPP, testoWebapp));
        final TextView sinc = bottone(a, d, "Sincronizza ora");
        sinc.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) {
            sinc.setEnabled(false);
            sinc.setText("Sincronizzazione in corso...");
            final android.content.Context app = a.getApplicationContext();
            new Thread(new Runnable() { @Override public void run() {
                Sincronizza.ora(app);
                a.runOnUiThread(new Runnable() { @Override public void run() {
                    sinc.setEnabled(true);
                    sinc.setText("Sincronizza ora");
                    testoWebapp.run();
                } });
            } }).start();
        } });
        l.addView(sinc);

        rinfresca.run();
        testoCal.run();
        testoWebapp.run();
        fuori.setTag(new Runnable[] {rinfresca, testoCal, testoWebapp});
        return fuori;
    }

    /** Da Principale.onResume e dopo il permesso del calendario. */
    static void rinfresca(View v) {
        if (v != null && v.getTag() instanceof Runnable[]) for (Runnable r : (Runnable[]) v.getTag()) r.run();
    }

    private static View segreto(final Activity a, float d, String nome, final String chiave, final Runnable dopo) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.VERTICAL);
        final EditText e = campo(a, nome, true);
        r.addView(e);
        TextView salva = bottone(a, d, "Salva");
        salva.setOnClickListener(new View.OnClickListener() { @Override public void onClick(View x) {
            String v = e.getText().toString().trim();
            e.setText("");
            if (v.isEmpty()) return;
            String esito;
            try { Cassaforte.salva(a, chiave, v); esito = "Chiave salvata"; }
            catch (Exception z) { esito = "Chiave non salvata (" + z.getClass().getSimpleName() + ")"; }
            Servizio.scrivi("motore: " + esito);
            e.setHint(esito);
            dopo.run();
        } });
        r.addView(salva);
        return r;
    }

    private static int px(float d, float dp) { return (int) (dp * d); }

    private static TextView testo(Activity a, String t, float dim, int c) {
        TextView v = new TextView(a);
        v.setText(t);
        v.setTextSize(dim);
        v.setTextColor(c);
        return v;
    }

    private static TextView bottone(Activity a, float d, String t) {
        TextView v = testo(a, t, 14, BLU);
        v.setPadding(0, px(d, 10), 0, px(d, 10));
        return v;
    }

    private static EditText campo(Activity a, String suggerimento, boolean segreto) {
        EditText e = new EditText(a);
        e.setHint(suggerimento);
        e.setHintTextColor(TENUE);
        e.setTextColor(TESTO);
        e.setSingleLine(true);
        e.setInputType(InputType.TYPE_CLASS_TEXT | (segreto ? InputType.TYPE_TEXT_VARIATION_PASSWORD : InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        e.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return e;
    }
}
