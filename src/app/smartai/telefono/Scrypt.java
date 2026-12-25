package app.smartai.telefono;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * scrypt scritto a mano (RFC 7914), per controllare il PIN della V nel telefono come fa il PC (pc\protocollo.mjs, pinGiusto:
 * scryptSync con i valori di Node, N=16384, r=8, p=1, 32 byte). Nessuna libreria: PBKDF2-HMAC-SHA256 e Salsa20/8 qui sotto.
 * Circa 16 MB di memoria e meno di un secondo su un telefono recente.
 */
final class Scrypt {
    private Scrypt() { }

    static byte[] scrypt(byte[] pin, byte[] sale, int n, int r, int p, int lunghezza) throws Exception {
        byte[] b = pbkdf2(pin, sale, p * 128 * r);
        int[] xy = new int[64 * r];
        int[] v = new int[32 * r * n];
        for (int i = 0; i < p; i++) romix(b, i * 128 * r, r, n, v, xy);
        return pbkdf2(pin, b, lunghezza);
    }

    private static byte[] pbkdf2(byte[] pin, byte[] sale, int lunghezza) throws Exception {
        if (pin.length == 0) throw new IllegalArgumentException("PIN vuoto");
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(pin, "HmacSHA256"));
        byte[] fuori = new byte[lunghezza];
        byte[] blocco = new byte[sale.length + 4];
        System.arraycopy(sale, 0, blocco, 0, sale.length);
        for (int i = 1, fatto = 0; fatto < lunghezza; i++) {
            blocco[sale.length] = (byte) (i >>> 24);
            blocco[sale.length + 1] = (byte) (i >>> 16);
            blocco[sale.length + 2] = (byte) (i >>> 8);
            blocco[sale.length + 3] = (byte) i;
            byte[] u = mac.doFinal(blocco);
            int k = Math.min(32, lunghezza - fatto);
            System.arraycopy(u, 0, fuori, fatto, k);
            fatto += k;
        }
        return fuori;
    }

    private static void romix(byte[] b, int da, int r, int n, int[] v, int[] xy) {
        int dim = 32 * r;
        int[] x = new int[dim];
        for (int k = 0; k < dim; k++) {
            int j = da + k * 4;
            x[k] = (b[j] & 255) | (b[j + 1] & 255) << 8 | (b[j + 2] & 255) << 16 | (b[j + 3] & 255) << 24;
        }
        for (int i = 0; i < n; i++) {
            System.arraycopy(x, 0, v, i * dim, dim);
            blockmix(x, r, xy);
        }
        for (int i = 0; i < n; i++) {
            int j = x[(2 * r - 1) * 16] & (n - 1);
            for (int k = 0; k < dim; k++) x[k] ^= v[j * dim + k];
            blockmix(x, r, xy);
        }
        for (int k = 0; k < dim; k++) {
            int j = da + k * 4;
            b[j] = (byte) x[k];
            b[j + 1] = (byte) (x[k] >>> 8);
            b[j + 2] = (byte) (x[k] >>> 16);
            b[j + 3] = (byte) (x[k] >>> 24);
        }
    }

    private static void blockmix(int[] b, int r, int[] y) {
        int[] x = new int[16];
        System.arraycopy(b, (2 * r - 1) * 16, x, 0, 16);
        for (int i = 0; i < 2 * r; i++) {
            for (int k = 0; k < 16; k++) x[k] ^= b[i * 16 + k];
            salsa8(x);
            System.arraycopy(x, 0, y, i * 16, 16);
        }
        for (int i = 0; i < r; i++) System.arraycopy(y, 2 * i * 16, b, i * 16, 16);
        for (int i = 0; i < r; i++) System.arraycopy(y, (2 * i + 1) * 16, b, (r + i) * 16, 16);
    }

    private static int g(int a, int s) { return (a << s) | (a >>> (32 - s)); }

    private static void salsa8(int[] b) {
        int[] x = b.clone();
        for (int i = 0; i < 8; i += 2) {
            x[4] ^= g(x[0] + x[12], 7); x[8] ^= g(x[4] + x[0], 9); x[12] ^= g(x[8] + x[4], 13); x[0] ^= g(x[12] + x[8], 18);
            x[9] ^= g(x[5] + x[1], 7); x[13] ^= g(x[9] + x[5], 9); x[1] ^= g(x[13] + x[9], 13); x[5] ^= g(x[1] + x[13], 18);
            x[14] ^= g(x[10] + x[6], 7); x[2] ^= g(x[14] + x[10], 9); x[6] ^= g(x[2] + x[14], 13); x[10] ^= g(x[6] + x[2], 18);
            x[3] ^= g(x[15] + x[11], 7); x[7] ^= g(x[3] + x[15], 9); x[11] ^= g(x[7] + x[3], 13); x[15] ^= g(x[11] + x[7], 18);
            x[1] ^= g(x[0] + x[3], 7); x[2] ^= g(x[1] + x[0], 9); x[3] ^= g(x[2] + x[1], 13); x[0] ^= g(x[3] + x[2], 18);
            x[6] ^= g(x[5] + x[4], 7); x[7] ^= g(x[6] + x[5], 9); x[4] ^= g(x[7] + x[6], 13); x[5] ^= g(x[4] + x[7], 18);
            x[11] ^= g(x[10] + x[9], 7); x[8] ^= g(x[11] + x[10], 9); x[9] ^= g(x[8] + x[11], 13); x[10] ^= g(x[9] + x[8], 18);
            x[12] ^= g(x[15] + x[14], 7); x[13] ^= g(x[12] + x[15], 9); x[14] ^= g(x[13] + x[12], 13); x[15] ^= g(x[14] + x[13], 18);
        }
        for (int k = 0; k < 16; k++) b[k] += x[k];
    }
}
