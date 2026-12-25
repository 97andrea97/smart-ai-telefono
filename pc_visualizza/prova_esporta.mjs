// Prova: l'esportazione ammette solo i campi dell'elenco e non tocca i segreti. Uso: node prova_esporta.mjs
import { readFileSync } from "node:fs";
import assert from "node:assert";
const src = readFileSync(new URL("../src/app/smartai/telefono/Esporta.java", import.meta.url), "utf8");
const elenco = (nome) => {
  const m = new RegExp(nome + "\\s*=\\s*\\{([^}]*)\\}").exec(src);
  assert(m, "elenco mancante: " + nome);
  return [...m[1].matchAll(/"([^"]+)"/g)].map((x) => x[1]);
};
const ammessi = [...elenco("CAMPI_VOCE"), ...elenco("CAMPI_IMPOSTAZIONI")];
assert.deepStrictEqual(elenco("CAMPI_VOCE"), ["testo", "tipo", "scadenza", "ora", "fatta"]);
assert.deepStrictEqual(elenco("CAMPI_IMPOSTAZIONI"), ["modello", "ricerca_google", "calendario"]);
const segreto = /gemini|chiave|gettone|gesto|impronta|token|password|segret|key|cassaforte|pin/i;
for (const c of ammessi) assert(!segreto.test(c), "campo sospetto: " + c);
// Il codice non deve leggere la Cassaforte ne' tutte le preferenze.
const codice = src.replace(/\/\*[\s\S]*?\*\//g, "").replace(/\/\/.*$/gm, "");
for (const vietato of ["Cassaforte", "getAll", "GEMINI", "gettone", "impronta"]) assert(!codice.includes(vietato), "vietato nel codice: " + vietato);
// Le chiavi scritte nel JSON sono solo quelle note.
const chiavi = new Set([...codice.matchAll(/\br\.put\("([^"]+)"|\bi\.put\("([^"]+)"/g)].map((x) => x[1] || x[2]));
const noti = new Set(["formato", "versione", "esportato", "lista", "impostazioni", "registro", "modello", "ricerca_google", "calendario"]);
for (const k of chiavi) assert(noti.has(k), "chiave non prevista: " + k);
// Il file d'esempio ha solo campi ammessi.
const es = JSON.parse(readFileSync(new URL("./esempio_dati_v.json", import.meta.url), "utf8"));
for (const v of es.lista) for (const k of Object.keys(v)) assert(elenco("CAMPI_VOCE").includes(k), "esempio: " + k);
for (const k of Object.keys(es.impostazioni)) assert(elenco("CAMPI_IMPOSTAZIONI").includes(k));
console.log("OK: campi ammessi", ammessi.join(", "));
