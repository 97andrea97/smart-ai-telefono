package app.smartai.telefono;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * Segreti del motore nel telefono (25/12/2026): la chiave Gemini e i dati dell'orologio V. Li digita Andrea nell'app; qui
 * si salvano cifrati (AES-GCM) con una chiave che sta nell'Android Keystore e non esce mai dal telefono. Nelle preferenze
 * resta solo il testo cifrato; niente nei registri. Se il Keystore perde la chiave (ripristino del telefono) il segreto
 * non si legge piu' e va ridigitato.
 */
final class Cassaforte {
    private Cassaforte() { }

    static final String GEMINI = "segreto_gemini";
    static final String OROLOGIO = "segreto_orologio_v";
    /** Token del dispositivo per la webapp v-lista (Sincronizza.java). */
    static final String WEBAPP = "segreto_token_webapp";
    private static final String ALIAS = "smartai_motore";

    private static synchronized SecretKey chiave() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) return ((KeyStore.SecretKeyEntry) ks.getEntry(ALIAS, null)).getSecretKey();
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return g.generateKey();
    }

    static synchronized void salva(Context c, String nome, String valore) throws Exception {
        if (valore == null || valore.isEmpty()) { Servizio.preferenze(c).edit().remove(nome).apply(); return; }
        Cipher x = Cipher.getInstance("AES/GCM/NoPadding");
        x.init(Cipher.ENCRYPT_MODE, chiave());
        byte[] iv = x.getIV();
        byte[] corpo = x.doFinal(valore.getBytes(StandardCharsets.UTF_8));
        byte[] tutto = new byte[1 + iv.length + corpo.length];
        tutto[0] = (byte) iv.length;
        System.arraycopy(iv, 0, tutto, 1, iv.length);
        System.arraycopy(corpo, 0, tutto, 1 + iv.length, corpo.length);
        Servizio.preferenze(c).edit().putString(nome, Base64.encodeToString(tutto, Base64.NO_WRAP)).commit();
    }

    /** Il segreto in chiaro, o null se non c'e' o non si legge. */
    static synchronized String leggi(Context c, String nome) {
        String s = Servizio.preferenze(c).getString(nome, null);
        if (s == null) return null;
        try {
            byte[] tutto = Base64.decode(s, Base64.NO_WRAP);
            int l = tutto[0] & 255;
            Cipher x = Cipher.getInstance("AES/GCM/NoPadding");
            x.init(Cipher.DECRYPT_MODE, chiave(), new GCMParameterSpec(128, tutto, 1, l));
            return new String(x.doFinal(tutto, 1 + l, tutto.length - 1 - l), StandardCharsets.UTF_8);
        } catch (Exception e) {
            Servizio.scrivi("motore: un segreto salvato non si legge piu', va ridigitato");
            return null;
        }
    }

    static boolean ha(Context c, String nome) { return Servizio.preferenze(c).contains(nome); }
}
