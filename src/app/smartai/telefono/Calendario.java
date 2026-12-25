package app.smartai.telefono;

import android.Manifest;
import android.content.ContentUris;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.CalendarContract;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * Agenda della V dal calendario del telefono (25/12/2026, motore nel telefono): legge con CalendarContract gli eventi
 * dell'account Google aggiunto al telefono (permesso READ_CALENDAR, sola lettura). Il calendario si sceglie nelle
 * impostazioni dell'app; senza scelta si leggono tutti quelli visibili.
 */
final class Calendario {
    private Calendario() { }

    static final String SCELTO = "motore_calendario";

    static boolean permesso(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED;
    }

    /** I calendari visibili: [{ id, nome, account }]. */
    static JSONArray calendari(Context c) {
        JSONArray r = new JSONArray();
        if (!permesso(c)) return r;
        String[] col = {CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, CalendarContract.Calendars.ACCOUNT_NAME};
        Cursor k = c.getContentResolver().query(CalendarContract.Calendars.CONTENT_URI, col, CalendarContract.Calendars.VISIBLE + "=1", null, null);
        if (k == null) return r;
        try {
            while (k.moveToNext()) {
                JSONObject o = new JSONObject();
                o.put("id", k.getLong(0));
                o.put("nome", k.getString(1));
                o.put("account", k.getString(2));
                r.put(o);
            }
        } catch (Exception ignorato) {
        } finally { k.close(); }
        return r;
    }

    /** Gli eventi di un giorno ("aaaa-mm-gg", vuoto = oggi): [{ ora, titolo }], in ordine. */
    static JSONArray giorno(Context c, String giorno) {
        JSONArray r = new JSONArray();
        if (!permesso(c)) return r;
        Calendar t = Calendar.getInstance();
        if (giorno != null && giorno.matches("\\d{4}-\\d{2}-\\d{2}")) {
            t.set(Integer.parseInt(giorno.substring(0, 4)), Integer.parseInt(giorno.substring(5, 7)) - 1, Integer.parseInt(giorno.substring(8, 10)));
        }
        t.set(Calendar.HOUR_OF_DAY, 0);
        t.set(Calendar.MINUTE, 0);
        t.set(Calendar.SECOND, 0);
        t.set(Calendar.MILLISECOND, 0);
        long da = t.getTimeInMillis();
        t.add(Calendar.DAY_OF_MONTH, 1);
        long a = t.getTimeInMillis();
        Uri.Builder u = CalendarContract.Instances.CONTENT_URI.buildUpon();
        ContentUris.appendId(u, da);
        ContentUris.appendId(u, a);
        long scelto = Servizio.preferenze(c).getLong(SCELTO, -1);
        String dove = scelto >= 0 ? CalendarContract.Instances.CALENDAR_ID + "=" + scelto : null;
        String[] col = {CalendarContract.Instances.BEGIN, CalendarContract.Instances.TITLE, CalendarContract.Instances.ALL_DAY};
        Cursor k = c.getContentResolver().query(u.build(), col, dove, null, CalendarContract.Instances.BEGIN + " ASC");
        if (k == null) return r;
        SimpleDateFormat f = new SimpleDateFormat("HH:mm", Locale.ITALY);
        try {
            while (k.moveToNext() && r.length() < 30) {
                JSONObject o = new JSONObject();
                o.put("ora", k.getInt(2) == 1 ? "tutto il giorno" : f.format(new Date(k.getLong(0))));
                o.put("titolo", k.getString(1) == null ? "" : k.getString(1));
                r.put(o);
            }
        } catch (Exception ignorato) {
        } finally { k.close(); }
        return r;
    }
}
