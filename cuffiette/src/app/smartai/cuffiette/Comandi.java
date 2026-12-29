package app.smartai.cuffiette;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * I comandi delle cuffiette (29/12/2026): per ogni segnale che arriva al telefono, l'azione scelta da Andrea nell'app,
 * salvata nelle preferenze (vale subito, senza ricompilare). Il telefono non vede i tocchi: vede il gesto assistente
 * (VOICE_COMMAND o ASSIST) e i tasti multimediali; le pressioni ripetute di Play/Pausa le conta Ascolto.
 */
final class Comandi {
    private Comandi() { }

    static final String ASSISTENTE = "assistente", PP1 = "pp1", PP2 = "pp2", PP3 = "pp3", AVANTI = "avanti", INDIETRO = "indietro";
    static final String[] SEGNALI = {ASSISTENTE, PP1, PP2, PP3, AVANTI, INDIETRO};
    static final String[] NOMI_SEGNALI = {"Gesto assistente", "Play/Pausa x1", "Play/Pausa x2", "Play/Pausa x3", "Avanti", "Indietro"};
    // Valori iniziali prudenti: il tocco singolo e i salti restano alla musica.
    private static final String[] INIZIALI = {"registra", "musica", "registra", "leggi", "musica", "musica"};

    static final String NIENTE = "niente", REGISTRA = "registra", LEGGI = "leggi", ANNULLA = "annulla", MUSICA = "musica";
    static final String[] AZIONI = {NIENTE, REGISTRA, LEGGI, ANNULLA, MUSICA};
    static final String[] NOMI_AZIONI = {"Niente", "Registra e invia a smart-AI", "Leggi l'ultima risposta di smart-AI",
            "Annulla la registrazione", "Passa il tasto alla musica"};

    private static SharedPreferences pref(Context c) { return c.getSharedPreferences("comandi", Context.MODE_PRIVATE); }

    static String azione(Context c, String segnale) {
        for (int i = 0; i < SEGNALI.length; i++) {
            if (SEGNALI[i].equals(segnale)) return pref(c).getString(segnale, INIZIALI[i]);
        }
        return NIENTE;
    }

    static void scegli(Context c, String segnale, String azione) { pref(c).edit().putString(segnale, azione).apply(); }

    static String nome(String segnale) {
        for (int i = 0; i < SEGNALI.length; i++) if (SEGNALI[i].equals(segnale)) return NOMI_SEGNALI[i];
        return segnale;
    }

    static int indiceAzione(String azione) {
        for (int i = 0; i < AZIONI.length; i++) if (AZIONI[i].equals(azione)) return i;
        return 0;
    }

    /** Modalita' comandi: accesa, Ascolto tiene i tasti multimediali; spenta, nessun processo resta acceso. */
    static boolean modo(Context c) { return pref(c).getBoolean("modo", false); }

    static void scegliModo(Context c, boolean acceso) { pref(c).edit().putBoolean("modo", acceso).apply(); }

    /** Prova dei tasti: finche' c'e' chi ascolta, i segnali si mostrano e non si eseguono. */
    interface Prova { void ricevuto(String testo); }

    static volatile Prova prova;

    static boolean inProva() { return prova != null; }

    static void segnala(String testo) {
        Prova p = prova;
        if (p != null) p.ricevuto(testo);
    }
}
