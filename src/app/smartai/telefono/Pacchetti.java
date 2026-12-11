package app.smartai.telefono;

import java.util.ArrayList;
import java.util.List;

/**
 * Messaggi a pacchetti, come main/telefono.c del firmware. Byte 0 di ogni pacchetto: PRIMO (dopo vengono 4 byte con la
 * lunghezza totale, little endian) e/o ULTIMO; poi i dati. Un pacchetto e' grande al massimo MTU - 3 byte.
 */
final class Pacchetti {
    static final int PRIMO = 0x01;
    static final int ULTIMO = 0x02;
    private static final int MASSIMO = 64 * 1024;   // il messaggio piu' grande dell'orologio sta sotto i 5 KB
    static final int MASSIMO_VALORE = 512;          // valore massimo di un attributo Bluetooth (specifica, e Android lo controlla)

    private byte[] buf;
    private int ricevuti;
    private boolean attivo;

    /** Aggiunge un pacchetto; restituisce il messaggio quando e' completo, altrimenti null. */
    byte[] arriva(byte[] p) {
        if (p == null || p.length < 1) return null;
        int i = 1;
        if ((p[0] & PRIMO) != 0) {
            attivo = false;
            if (p.length < 5) return null;
            int totale = (p[1] & 255) | (p[2] & 255) << 8 | (p[3] & 255) << 16 | (p[4] & 255) << 24;
            if (totale < 1 || totale > MASSIMO) return null;
            buf = new byte[totale];
            ricevuti = 0;
            attivo = true;
            i = 5;
        }
        if (!attivo) return null;
        int m = p.length - i;
        if (ricevuti + m > buf.length) { attivo = false; return null; }
        System.arraycopy(p, i, buf, ricevuti, m);
        ricevuti += m;
        if ((p[0] & ULTIMO) == 0) return null;
        attivo = false;
        return ricevuti == buf.length ? buf : null;
    }

    void azzera() { attivo = false; buf = null; }

    /** Divide un messaggio in pacchetti per la MTU concordata. */
    static List<byte[]> dividi(byte[] msg, int mtu) {
        // Con la MTU di 517 il carico sarebbe 514, ma Android rifiuta un valore oltre i 512 byte del Bluetooth
        // (IllegalArgumentException in writeCharacteristic, l'app si chiudeva: 11/12/2026).
        int carico = Math.min(Math.max(mtu, 23) - 3, MASSIMO_VALORE);
        List<byte[]> out = new ArrayList<>();
        int fatto = 0;
        boolean primo = true;
        while (primo || fatto < msg.length) {
            int h = primo ? 5 : 1;
            int m = Math.min(carico - h, msg.length - fatto);
            byte[] p = new byte[h + m];
            p[0] = (byte) (primo ? PRIMO : 0);
            if (primo) for (int k = 0; k < 4; k++) p[1 + k] = (byte) (msg.length >>> (8 * k));
            System.arraycopy(msg, fatto, p, h, m);
            fatto += m;
            if (fatto == msg.length) p[0] |= ULTIMO;
            out.add(p);
            primo = false;
        }
        return out;
    }
}
