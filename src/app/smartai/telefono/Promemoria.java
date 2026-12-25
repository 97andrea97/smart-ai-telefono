package app.smartai.telefono;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Calendar;
import java.util.HashSet;
import java.util.Set;

/**
 * Solo app V (23/12/2026): una notifica sul telefono all'ora di ogni promemoria della lista di V.
 * La lista la da' il PC (GET /api/orologio_v/todo, la stessa della pagina To do; serve il telefono nel tailnet). Ogni voce
 * aperta con giorno e ora ha la sua sveglia esatta di Android (AlarmManager); con il solo giorno suona alle 9:00 di quel
 * giorno; senza giorno niente notifica. Le ore gia' passate si saltano. La copia del programma resta nelle preferenze:
 * all'avvio del telefono le sveglie si rimettono da li', anche senza rete. La lista si rilegge quando si apre l'app e ogni
 * 15 minuti mentre il ponte e' acceso (Servizio): nessun servizio in piu'. Le voci fatte, tolte o cambiate perdono la
 * sveglia al primo rilevamento.
 * Questo ricevitore c'e' solo nel manifesto della V (costruisci.sh toglie il blocco "solo V" per l'app A).
 */
public final class Promemoria extends BroadcastReceiver {
    static final String SUONA = "app.smartai.telefono.PROMEMORIA";
    static final long OGNI_MS = 15 * 60 * 1000L;
    private static final String CANALE = "promemoria";
    private static final String CHIAVE = "promemoria_v";
    private static final int ORA_SOLO_GIORNO = 9;

    @Override
    public void onReceive(Context c, Intent i) {
        String a = i.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(a) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(a)) {
            programma(c, salvato(c));
            return;
        }
        if (!SUONA.equals(a) || i.getData() == null) return;
        // Il testo viene dalla copia salvata, non dall'intento: un'altra app non puo' far comparire testi suoi.
        String id = i.getData().getSchemeSpecificPart();
        JSONArray p = salvato(c);
        for (int k = 0; k < p.length(); k++) {
            JSONObject v = p.optJSONObject(k);
            if (v != null && id.equals(v.optString("id"))) { notifica(c, id, v.optString("testo")); return; }
        }
    }

    /** Rilegge la lista dal PC in un filo suo e rifa' le sveglie. Senza rete restano quelle di prima. */
    static void aggiorna(Context c) {
        final Context app = c.getApplicationContext();
        new Thread(new Runnable() { @Override public void run() {
            try {
                // Motore nel telefono acceso (25/12/2026): la lista e' quella nel telefono (Lista.java), niente PC.
                JSONArray nuovo = daLista(Motore.acceso(app) ? Lista.aperte(app)
                        : new JSONObject(scarica(Variante.LISTA)).optJSONArray("aperte"));
                synchronized (Promemoria.class) {
                    JSONArray vecchio = salvato(app);
                    Set<String> restano = new HashSet<>();
                    for (int k = 0; k < nuovo.length(); k++) restano.add(nuovo.getJSONObject(k).getString("id"));
                    AlarmManager am = app.getSystemService(AlarmManager.class);
                    for (int k = 0; k < vecchio.length(); k++) {
                        String id = vecchio.getJSONObject(k).optString("id");
                        if (!restano.contains(id)) am.cancel(sveglia(app, id));
                    }
                    Servizio.preferenze(app).edit().putString(CHIAVE, nuovo.toString()).apply();
                    programma(app, nuovo);
                }
            } catch (Exception e) {
                Servizio.scrivi("promemoria: lista non letta (" + e.getClass().getSimpleName() + "), restano le sveglie di prima");
            }
        } }, "promemoria").start();
    }

    // Le voci aperte con un giorno: { id, quando (ms), testo }. Ora assente: le 9:00 del giorno.
    static JSONArray daLista(JSONArray aperte) throws Exception {
        JSONArray r = new JSONArray();
        if (aperte == null) return r;
        for (int k = 0; k < aperte.length(); k++) {
            JSONObject v = aperte.getJSONObject(k);
            String giorno = v.optString("scadenza", "");
            if (v.isNull("scadenza") || !giorno.matches("\\d{4}-\\d{2}-\\d{2}")) continue;
            String ora = v.isNull("ora") ? "" : v.optString("ora", "");
            int hh = ORA_SOLO_GIORNO, mm = 0;
            if (ora.matches("\\d{2}:\\d{2}")) { hh = Integer.parseInt(ora.substring(0, 2)); mm = Integer.parseInt(ora.substring(3)); }
            Calendar t = Calendar.getInstance();
            t.clear();
            t.set(Integer.parseInt(giorno.substring(0, 4)), Integer.parseInt(giorno.substring(5, 7)) - 1,
                    Integer.parseInt(giorno.substring(8, 10)), hh, mm, 0);
            JSONObject p = new JSONObject();
            p.put("id", v.getString("id"));
            p.put("quando", t.getTimeInMillis());
            p.put("testo", v.optString("testo", ""));
            r.put(p);
        }
        return r;
    }

    private static synchronized void programma(Context c, JSONArray p) {
        AlarmManager am = c.getSystemService(AlarmManager.class);
        boolean esatte = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
        long adesso = System.currentTimeMillis();
        int n = 0;
        for (int k = 0; k < p.length(); k++) {
            JSONObject v = p.optJSONObject(k);
            if (v == null) continue;
            String id = v.optString("id");
            long quando = v.optLong("quando");
            PendingIntent s = sveglia(c, id);
            if (quando <= adesso) { am.cancel(s); continue; }
            if (esatte) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quando, s);
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, quando, s);
            n++;
        }
        Servizio.scrivi("promemoria: " + n + " sveglie" + (esatte ? "" : " non esatte (consenti 'Sveglie e promemoria' nelle Impostazioni)"));
    }

    private static PendingIntent sveglia(Context c, String id) {
        Intent i = new Intent(SUONA, Uri.fromParts("promemoria", id, null), c, Promemoria.class);
        return PendingIntent.getBroadcast(c, 0, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private static JSONArray salvato(Context c) {
        try { return new JSONArray(Servizio.preferenze(c).getString(CHIAVE, "[]")); }
        catch (Exception e) { return new JSONArray(); }
    }

    private static void notifica(Context c, String id, String testo) {
        NotificationManager nm = c.getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CANALE, "Promemoria della V", NotificationManager.IMPORTANCE_HIGH));
        PendingIntent apri = PendingIntent.getActivity(c, 0, new Intent(Intent.ACTION_VIEW, Uri.parse(Variante.TODO)), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(c, CANALE)
                .setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle("Promemoria")
                .setContentText(testo)
                .setStyle(new Notification.BigTextStyle().bigText(testo))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setContentIntent(apri)
                .setAutoCancel(true)
                .build();
        try { nm.notify(id.hashCode(), n); } catch (RuntimeException e) { Servizio.scrivi("promemoria: notifica negata"); }
    }

    private static String scarica(String indirizzo) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(indirizzo).openConnection();
        try {
            c.setConnectTimeout(15000);
            c.setReadTimeout(15000);
            c.setUseCaches(false);
            c.setInstanceFollowRedirects(false);
            if (c.getResponseCode() != 200) throw new java.io.IOException("stato " + c.getResponseCode());
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                byte[] b = new byte[8192];
                int n;
                while ((n = in.read(b)) > 0) {
                    out.write(b, 0, n);
                    if (out.size() > 4 * 1024 * 1024) throw new java.io.IOException("lista troppo grande");
                }
                return new String(out.toByteArray(), StandardCharsets.UTF_8);
            }
        } finally { c.disconnect(); }
    }
}
