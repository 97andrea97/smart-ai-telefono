package app.smartai.telefono;

import android.content.Context;

/**
 * Le due app dallo stesso codice (23/12/2026): "smart-AI smartwatch A" (app.smartai.telefono) per l'orologio A e
 * "smart-AI smartwatch V" (app.smartai.telefono.v) per l'orologio V (nomi dal 29/12/2026). Nomi di pacchetto diversi: si installano insieme e ognuna ha preferenze sue,
 * quindi il suo abbinamento. Le distingue solo il nome del pacchetto, che mette costruisci.sh.
 */
final class Variante {
    private Variante() { }

    static boolean v(Context c) { return c.getPackageName().endsWith(".v"); }

    /** Il nome Bluetooth esatto dell'orologio da servire (firmware: main/telefono.c). */
    static String nomeOrologio(Context c) { return v(c) ? "smart-ai orologio V" : "smart-ai orologio"; }

    /** Il file della release da scaricare con Aggiorna app. Nomi nuovi dal 29/12/2026; la release porta anche le copie coi
     *  nomi vecchi (smart-ai-telefono.apk, smart-ai-telefono-v.apk) per le app gia' installate che cercano quelli. */
    static String apk(Context c) { return v(c) ? "smart-ai-smartwatch-v.apk" : "smart-ai-smartwatch-a.apk"; }

    static String titolo(Context c) { return v(c) ? "smart-AI smartwatch V" : "smart-AI smartwatch A"; }

    /** Solo per la V: la webapp di Vido e la pagina To do della V servita dal PC (tailnet). */
    static final String VIDO = "https://esperto.gaespis.it/";
    static final String TODO = "https://nitrov16-andr.tail57d9c1.ts.net:8460/"; // 30/12/2026: la lista di Guido, servizio v-guido sul Nitro (rete privata)
    /** La stessa lista in JSON, per le notifiche dei promemoria (Promemoria.java). */
    static final String LISTA = "https://nitrov16-andr.tail57d9c1.ts.net:8460/api/orologio_v/todo";
}
