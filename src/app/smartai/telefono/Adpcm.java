package app.smartai.telefono;

/**
 * IMA ADPCM fra telefono e orologio V, uguale a pc\adpcm.mjs e al firmware (stesse tabelle). Un pezzo:
 * byte 0-1 primo campione int16 little endian, byte 2 indice del passo (0-88), byte 3 zero, poi 4 bit a campione dal
 * secondo, prima il nibble basso. Il numero di campioni viaggia a parte (campo n).
 */
final class Adpcm {
    private Adpcm() { }

    private static final int[] PASSI = {
        7, 8, 9, 10, 11, 12, 13, 14, 16, 17, 19, 21, 23, 25, 28, 31, 34, 37, 41, 45, 50, 55, 60, 66, 73, 80, 88, 97, 107, 118,
        130, 143, 157, 173, 190, 209, 230, 253, 279, 307, 337, 371, 408, 449, 494, 544, 598, 658, 724, 796, 876, 963, 1060,
        1166, 1282, 1411, 1552, 1707, 1878, 2066, 2272, 2499, 2749, 3024, 3327, 3660, 4026, 4428, 4871, 5358, 5894, 6484,
        7132, 7845, 8630, 9493, 10442, 11487, 12635, 13899, 15289, 16818, 18500, 20350, 22385, 24623, 27086, 29794, 32767,
    };
    private static final int[] SALTI = {-1, -1, -1, -1, 2, 4, 6, 8, -1, -1, -1, -1, 2, 4, 6, 8};

    static int byteDi(int n) { return n <= 0 ? 0 : 4 + (n - 1 + 1) / 2; }

    private static int stringi(int v, int a, int b) { return v < a ? a : v > b ? b : v; }

    /** campioni int16 -> pezzo ADPCM. */
    static byte[] codifica(short[] s, int da, int n) {
        byte[] d = new byte[byteDi(n)];
        if (n == 0) return d;
        int pred = s[da], ind = 0;
        d[0] = (byte) pred;
        d[1] = (byte) (pred >> 8);
        for (int k = 1; k < n; k++) {
            int passo = PASSI[ind];
            int diff = s[da + k] - pred;
            int cod = 0;
            if (diff < 0) { cod = 8; diff = -diff; }
            int vp = passo >> 3;
            if (diff >= passo) { cod |= 4; diff -= passo; vp += passo; }
            passo >>= 1;
            if (diff >= passo) { cod |= 2; diff -= passo; vp += passo; }
            passo >>= 1;
            if (diff >= passo) { cod |= 1; vp += passo; }
            pred = stringi((cod & 8) != 0 ? pred - vp : pred + vp, -32768, 32767);
            ind = stringi(ind + SALTI[cod], 0, 88);
            int b = 4 + ((k - 1) >> 1);
            d[b] |= (byte) (((k - 1) & 1) != 0 ? cod << 4 : cod);
        }
        return d;
    }

    /** pezzo ADPCM -> PCM 16 bit little endian, oppure null se lunghezza o intestazione non tornano. */
    static byte[] decodifica(byte[] d, int n) {
        if (n < 1 || d.length != byteDi(n) || (d[2] & 255) > 88 || d[3] != 0) return null;
        byte[] pcm = new byte[n * 2];
        int pred = (short) ((d[0] & 255) | (d[1] << 8)), ind = d[2] & 255;
        pcm[0] = d[0];
        pcm[1] = d[1];
        for (int k = 1; k < n; k++) {
            int b = d[4 + ((k - 1) >> 1)] & 255;
            int cod = ((k - 1) & 1) != 0 ? b >> 4 : b & 15;
            int passo = PASSI[ind];
            int vp = passo >> 3;
            if ((cod & 4) != 0) vp += passo;
            if ((cod & 2) != 0) vp += passo >> 1;
            if ((cod & 1) != 0) vp += passo >> 2;
            pred = stringi((cod & 8) != 0 ? pred - vp : pred + vp, -32768, 32767);
            ind = stringi(ind + SALTI[cod], 0, 88);
            pcm[k * 2] = (byte) pred;
            pcm[k * 2 + 1] = (byte) (pred >> 8);
        }
        return pcm;
    }
}
