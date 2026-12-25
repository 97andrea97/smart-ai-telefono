package app.smartai.telefono;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;

import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Locale;

/**
 * Abbinamento dell'orologio V fatto dal telefono (25/12/2026), senza PC. Stesso procedimento della pagina Orologio del PC
 * (pc\servizio.mjs, /api/orologio; firmware orologio\main\seriale.c, invariato): col cavo USB (il telefono fa da host, OTG)
 * si manda all'orologio una riga JSON {"cmd":"abbina","ponte","gettone","chiave"}. Chiave delle buste e gettone li genera
 * il telefono (SecureRandom); del gesto di sblocco resta solo l'impronta scrypt (N 16384, r 8, p 1, come il PC). Tutto va
 * nella Cassaforte; niente nel registro. Un abbinamento nuovo sostituisce quello del PC: il PC non apre piu' le buste della V.
 */
final class Abbinamento {
    private Abbinamento() { }

    /** Espressif (ESP32-S3, porta USB Serial/JTAG dell'orologio). */
    private static final int VID_ESPRESSIF = 0x303A;
    /** Il ponte di Cloudflare del PC (pc\regole.mjs, PONTE_URL): il firmware vuole un indirizzo https; la V col telefono non lo usa. */
    private static final String PONTE = "https://smart-ai-ponte.97andreaespis.workers.dev";
    private static final int GESTO_MIN = 4, GESTO_MAX = 16, ATTESA_MS = 4000;
    private static final String PERMESSO = "app.smartai.telefono.PERMESSO_USB";

    /** Stessa regola di pc\gesto.mjs: da 4 a 16 punti (1-9), mai lo stesso due volte di fila. */
    static boolean gestoValido(String g) {
        if (g == null || g.length() < GESTO_MIN || g.length() > GESTO_MAX || !g.matches("[1-9]+")) return false;
        for (int i = 1; i < g.length(); i++) if (g.charAt(i) == g.charAt(i - 1)) return false;
        return true;
    }

    /** Da chiamare fuori dal filo principale (scrypt e USB). Torna una riga di esito, senza segreti. */
    static synchronized String abbina(Context c, String gesto) {
        if (!gestoValido(gesto)) return "Gesto non valido: da 4 a 16 punti (1-9), mai lo stesso due volte di fila";
        UsbManager um = (UsbManager) c.getSystemService(Context.USB_SERVICE);
        UsbDevice dev = null;
        if (um != null) for (UsbDevice x : um.getDeviceList().values()) if (x.getVendorId() == VID_ESPRESSIF) dev = x;
        if (dev == null) return "Orologio non trovato: collegalo al telefono col cavo USB e riprova";
        if (!um.hasPermission(dev)) {
            Intent i = new Intent(PERMESSO).setPackage(c.getPackageName());
            um.requestPermission(dev, PendingIntent.getBroadcast(c, 0, i, PendingIntent.FLAG_IMMUTABLE));
            return "Consenti l'accesso all'orologio, poi tocca di nuovo Abbina l'orologio";
        }
        UsbInterface dati = null;
        UsbEndpoint in = null, out = null;
        for (int k = 0; k < dev.getInterfaceCount() && dati == null; k++) {
            UsbInterface f = dev.getInterface(k);
            if (f.getInterfaceClass() != UsbConstants.USB_CLASS_CDC_DATA) continue;
            for (int e = 0; e < f.getEndpointCount(); e++) {
                UsbEndpoint p = f.getEndpoint(e);
                if (p.getType() != UsbConstants.USB_ENDPOINT_XFER_BULK) continue;
                if (p.getDirection() == UsbConstants.USB_DIR_IN) in = p; else out = p;
            }
            if (in != null && out != null) dati = f; else { in = null; out = null; }
        }
        if (dati == null) return "Porta seriale dell'orologio non trovata";
        UsbDeviceConnection con = um.openDevice(dev);
        if (con == null) return "Orologio non apribile: scollega e ricollega il cavo";
        byte[] chiave = new byte[32], gettone = new byte[32], sale = new byte[16];
        try {
            if (!con.claimInterface(dati, true)) return "Porta seriale dell'orologio occupata";
            // Nessun comando sulle linee DTR/RTS: sulla porta USB dell'ESP32-S3 servono a riavviare il chip.
            resto.setLength(0);
            leggiRiga(con, in, 300);   // via i registri gia' in coda
            JSONObject info = comando(con, in, out, "{\"cmd\":\"info\"}");
            if (info == null) return "L'orologio non risponde sul cavo";
            if (!"vido".equals(info.optString("disp"))) return "Questo non e' l'orologio V";

            SecureRandom caso = new SecureRandom();
            caso.nextBytes(chiave);
            caso.nextBytes(gettone);
            caso.nextBytes(sale);
            byte[] impronta = Scrypt.scrypt(gesto.getBytes(StandardCharsets.UTF_8), sale, 16384, 8, 1, 32);
            JSONObject r = comando(con, in, out, new JSONObject().put("cmd", "abbina").put("ponte", PONTE)
                    .put("gettone", esa(gettone)).put("chiave", esa(chiave)).toString());
            if (r == null) return "L'orologio non ha confermato: riprova";
            if (!r.optBoolean("ok")) return "L'orologio ha rifiutato (" + r.optString("motivo") + ")";

            JSONObject s = new JSONObject();
            s.put("chiave", esa(chiave));
            s.put("pin", new JSONObject().put("sale", esa(sale)).put("impronta", esa(impronta)));
            s.put("ultimoVisto", 0);   // memoria_abbina azzera i contatori dell'orologio
            s.put("contatorePc", 0);
            s.put("erroriPin", 0);
            s.put("sbloccatoFinoA", 0);
            s.put("scollegato", false);
            synchronized (Motore.class) { Cassaforte.salva(c, Cassaforte.OROLOGIO, s.toString()); }
            return "Orologio abbinato al telefono: scollega il cavo";
        } catch (Exception e) {
            return "Abbinamento non riuscito (" + e.getClass().getSimpleName() + ")";
        } finally {
            Arrays.fill(chiave, (byte) 0);
            Arrays.fill(gettone, (byte) 0);
            con.releaseInterface(dati);
            con.close();
        }
    }

    /** Manda una riga e aspetta la risposta dell'orologio, quella che comincia per "@@" (il resto sono registri). */
    private static JSONObject comando(UsbDeviceConnection con, UsbEndpoint in, UsbEndpoint out, String riga) throws Exception {
        byte[] b = (riga + "\n").getBytes(StandardCharsets.UTF_8);
        byte[] pezzo = new byte[64];
        for (int da = 0; da < b.length; ) {
            int l = Math.min(64, b.length - da);
            System.arraycopy(b, da, pezzo, 0, l);   // senza l'offset di bulkTransfer, che c'e' solo da Android 9
            int n = con.bulkTransfer(out, pezzo, l, 1000);
            if (n <= 0) { Arrays.fill(b, (byte) 0); Arrays.fill(pezzo, (byte) 0); return null; }
            da += n;
        }
        Arrays.fill(b, (byte) 0);
        Arrays.fill(pezzo, (byte) 0);
        long fine = System.currentTimeMillis() + ATTESA_MS;
        while (System.currentTimeMillis() < fine) {
            String l = leggiRiga(con, in, (int) Math.max(1, fine - System.currentTimeMillis()));
            if (l == null) return null;
            int k = l.indexOf("@@");
            if (k >= 0) return new JSONObject(l.substring(k + 2).trim());
        }
        return null;
    }

    private static final StringBuilder resto = new StringBuilder();

    /** Una riga dalla porta, o null se in `ms` non arriva niente di completo. */
    private static String leggiRiga(UsbDeviceConnection con, UsbEndpoint in, int ms) {
        long fine = System.currentTimeMillis() + ms;
        byte[] buf = new byte[512];
        while (true) {
            int a = resto.indexOf("\n");
            if (a >= 0) { String l = resto.substring(0, a); resto.delete(0, a + 1); return l; }
            long manca = fine - System.currentTimeMillis();
            if (manca <= 0) { resto.setLength(0); return null; }
            int n = con.bulkTransfer(in, buf, buf.length, (int) Math.min(manca, 200));
            if (n > 0) resto.append(new String(buf, 0, n, StandardCharsets.UTF_8));
        }
    }

    private static String esa(byte[] b) {
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format(Locale.ROOT, "%02x", x & 255));
        return s.toString();
    }
}
