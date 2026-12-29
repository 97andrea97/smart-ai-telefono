package app.smartai.telefono;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * Tasto "Aggiorna app": legge l'ultima release app-<commit> del repo pubblico, scarica l'apk, ne controlla la sha256
 * e lo installa con l'installatore di Android. Android accetta l'aggiornamento solo se e' firmato con la stessa chiave
 * dell'app installata: e' questa la garanzia vera, la sha256 scarta solo un file arrivato rotto.
 * La prima volta Android chiede di permettere all'app di installare e di confermare; dalla volta dopo, da Android 12,
 * l'app installa da sola (e' lei l'installatrice della versione presente). Il ricevitore riceve l'esito.
 */
public final class Aggiorna extends BroadcastReceiver {
    // Pagine di github.com e non l'API: l'API senza accesso concede 60 richieste l'ora per indirizzo di casa, e un PC
    // sulla stessa rete puo' consumarle (12/12/2026: "GitHub risponde 403"). L'ultima release si legge dal rimando.
    private static final String RELEASE = "https://github.com/97andrea97/smart-ai-telefono/releases/latest";
    private static final String SCARICA = "https://github.com/97andrea97/smart-ai-telefono/releases/download/";
    // Il nome del file nella release dipende dall'app: smart-ai-smartwatch-a.apk o smart-ai-smartwatch-v.apk (Variante).
    static volatile boolean inCorso = false;

    /** Parte dal tasto; lavora su un filo suo e scrive l'esito nel registro della schermata. */
    static void avvia(final Context c) {
        if (inCorso) return;
        inCorso = true;
        final Context app = c.getApplicationContext();
        new Thread(new Runnable() { @Override public void run() {
            try { scarica(app); } catch (Exception e) {
                Servizio.scrivi("aggiornamento non riuscito: " + e.getClass().getSimpleName() + " " + e.getMessage());
                inCorso = false;
            }
        } }).start();
    }

    private static void scarica(Context c) throws Exception {
        String mia = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        String tag = ultimaRelease();
        if (tag.equals("app-" + mia)) {
            Servizio.scrivi("app gia' aggiornata (" + mia + ")");
            inCorso = false;
            return;
        }
        final String APK = Variante.apk(c);
        String indApk = SCARICA + tag + "/" + APK, indSha = indApk + ".sha256";
        String attesa = new String(leggi(indSha), "UTF-8").trim().split("\\s+")[0].toLowerCase();
        Servizio.scrivi("scarico " + tag + "...");
        byte[] apk = leggi(indApk);
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        StringBuilder h = new StringBuilder();
        for (byte b : md.digest(apk)) h.append(String.format("%02x", b));
        if (!h.toString().equals(attesa)) throw new Exception("impronta diversa: file rotto, riprova");

        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p = new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(c.getPackageName());
        if (Build.VERSION.SDK_INT >= 31) p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        int id = pi.createSession(p);
        PackageInstaller.Session s = pi.openSession(id);
        try {
            OutputStream o = s.openWrite(APK, 0, apk.length);
            o.write(apk);
            s.fsync(o);
            o.close();
            int f = PendingIntent.FLAG_UPDATE_CURRENT | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            PendingIntent esito = PendingIntent.getBroadcast(c, id, new Intent(c, Aggiorna.class), f);
            Servizio.scrivi("installo " + tag + ": l'app si riapre da sola");
            s.commit(esito.getIntentSender());
        } catch (Exception e) {
            s.abandon();
            throw e;
        } finally {
            s.close();
        }
    }

    /** Nome dell'ultima release (app-<commit>), letto dal rimando di .../releases/latest verso .../releases/tag/<nome>. */
    private static String ultimaRelease() throws Exception {
        HttpURLConnection k = (HttpURLConnection) new URL(RELEASE).openConnection();
        k.setRequestProperty("User-Agent", "smart-ai-telefono");
        k.setConnectTimeout(15000);
        k.setReadTimeout(30000);
        k.setInstanceFollowRedirects(false);
        try {
            int codice = k.getResponseCode();
            String dove = k.getHeaderField("Location");
            int i = dove == null ? -1 : dove.indexOf("/tag/");
            if (codice / 100 != 3 || i < 0) throw new Exception("GitHub risponde " + codice + " senza release");
            return dove.substring(i + 5);
        } finally {
            k.disconnect();
        }
    }

    private static byte[] leggi(String indirizzo) throws Exception {
        HttpURLConnection k = (HttpURLConnection) new URL(indirizzo).openConnection();
        k.setRequestProperty("User-Agent", "smart-ai-telefono");
        k.setConnectTimeout(15000);
        k.setReadTimeout(30000);
        k.setInstanceFollowRedirects(true);
        try {
            int codice = k.getResponseCode();
            if (codice != 200) throw new Exception("GitHub risponde " + codice);
            InputStream in = k.getInputStream();
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
            return b.toByteArray();
        } finally {
            k.disconnect();
        }
    }

    /** Esito dell'installatore. Se serve un tocco di Andrea (la prima volta), apre la sua schermata. */
    @Override
    public void onReceive(Context c, Intent i) {
        int st = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (st == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent conferma = i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (conferma != null) {
                conferma.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                c.startActivity(conferma);
            }
            Servizio.scrivi("conferma l'aggiornamento (solo la prima volta)");
            return;
        }
        inCorso = false;
        if (st != PackageInstaller.STATUS_SUCCESS) {
            Servizio.scrivi("aggiornamento non riuscito: " + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
        }
    }
}
