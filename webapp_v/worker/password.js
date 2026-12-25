// Impronta della password e dei token, solo WebCrypto (gira uguale nel Worker e in node per le prove).
// Della password si salva solo { sale, iterazioni, impronta }: PBKDF2-SHA256, sale casuale di 16 byte.
// 100000 giri: il massimo che il runtime dei Worker accetta per PBKDF2.

export const ITERAZIONI = 100000;
const testo = new TextEncoder();

export function b64(byte) {
  let s = "";
  for (const x of byte) s += String.fromCharCode(x);
  return btoa(s);
}

export function daB64(s) {
  const r = atob(s);
  const b = new Uint8Array(r.length);
  for (let i = 0; i < r.length; i++) b[i] = r.charCodeAt(i);
  return b;
}

async function deriva(password, sale, iterazioni) {
  const k = await crypto.subtle.importKey("raw", testo.encode(password), "PBKDF2", false, ["deriveBits"]);
  return new Uint8Array(await crypto.subtle.deriveBits({ name: "PBKDF2", hash: "SHA-256", salt: sale, iterations: iterazioni }, k, 256));
}

export async function impronta(password) {
  const sale = crypto.getRandomValues(new Uint8Array(16));
  return { alg: "PBKDF2-SHA256", iterazioni: ITERAZIONI, sale: b64(sale), impronta: b64(await deriva(password, sale, ITERAZIONI)) };
}

export async function verifica(password, salvata) {
  if (!salvata || typeof password !== "string") return false;
  const d = await deriva(password, daB64(salvata.sale), salvata.iterazioni);
  return uguali(d, daB64(salvata.impronta));
}

/** Confronto a tempo costante. */
export function uguali(a, b) {
  if (a.length !== b.length) return false;
  let x = 0;
  for (let i = 0; i < a.length; i++) x |= a[i] ^ b[i];
  return x === 0;
}

/** Un segreto nuovo (sessione o token del dispositivo): 32 byte casuali in base64url. */
export function segretoNuovo() {
  return b64(crypto.getRandomValues(new Uint8Array(32))).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
}

/** Hash SHA-256 in esadecimale: basta per segreti casuali di 32 byte (niente sale). */
export async function hash(s) {
  const d = new Uint8Array(await crypto.subtle.digest("SHA-256", testo.encode(s)));
  return [...d].map((x) => x.toString(16).padStart(2, "0")).join("");
}
