// node webapp_v/prove/prova_fusione.mjs : la regola di fusione (vince l'ultima modifica, "tolta" non torna indietro).
import assert from "node:assert/strict";
import { fondi, valida, vince } from "../worker/fusione.js";

const ADESSO = 1_800_000_000_000;
const v = (id, testo, t, altro = {}) => valida({ id, testo, tipo: "spesa", aggiornato_il: t, ...altro }, ADESSO);

// voce nuova entra
let r = fondi([], [v("a", "latte", 10)], ADESSO);
assert.equal(r.voci.length, 1);
assert.equal(r.cambiate.length, 1);

// la modifica piu' recente vince, quella vecchia no
r = fondi([v("a", "latte", 10)], [v("a", "latte intero", 20)], ADESSO);
assert.equal(r.voci[0].testo, "latte intero");
r = fondi([v("a", "latte intero", 20)], [v("a", "latte", 10)], ADESSO);
assert.equal(r.voci[0].testo, "latte intero");
assert.equal(r.cambiate.length, 0);

// cancellazione come segno: resta, e una copia vecchia non la resuscita
r = fondi([v("a", "latte", 10)], [v("a", "latte", 30, { tolta: true })], ADESSO);
assert.equal(r.voci[0].tolta, true);
r = fondi(r.voci, [v("a", "latte", 20)], ADESSO);
assert.equal(r.voci[0].tolta, true);

// a pari tempo vince "tolta", e l'esito non dipende dall'ordine
const x = v("a", "latte", 50), y = v("a", "latte", 50, { tolta: true });
assert.equal(vince(x, y), true);
assert.equal(vince(y, x), false);
const z1 = v("b", "pane", 60), z2 = v("b", "pasta", 60);
assert.deepEqual(fondi([z1], [z2], ADESSO).voci, fondi([z2], [z1], ADESSO).voci);

// due parti convergono: telefono e webapp si scambiano le liste
const telefono = [v("a", "latte", 10), v("b", "pane", 40, { fatta: true })];
const web = [v("a", "latte scremato", 30), v("b", "pane", 20), v("c", "dentista", 25, { tipo: "cosa", scadenza: "2026-12-30", ora: "09:30" })];
const server = fondi(web, telefono, ADESSO).voci;
const tel = fondi(telefono, server, ADESSO).voci;
const ordina = (l) => [...l].sort((p, q) => p.id.localeCompare(q.id));
assert.deepEqual(ordina(tel), ordina(server));
assert.equal(server.find((q) => q.id === "a").testo, "latte scremato");
assert.equal(server.find((q) => q.id === "b").fatta, true);

// validazione: voci rotte scartate, campi ripuliti, orologio troppo avanti riportato a adesso
assert.equal(valida({ id: "", testo: "x" }), null);
assert.equal(valida({ id: "a b", testo: "x" }), null);
assert.equal(valida({ id: "a", testo: "   " }), null);
const p = valida({ id: "a", testo: " t ", tipo: "boh", scadenza: "30/12", ora: "9:30", aggiornato_il: ADESSO + 3600_000 }, ADESSO);
assert.deepEqual(p, { id: "a", testo: "t", tipo: "cosa", scadenza: null, ora: null, fatta: false, tolta: false, aggiornato_il: ADESSO });
assert.equal(valida({ id: "a", testo: "x".repeat(500) }).testo.length, 200);
assert.equal(fondi([], [null, { id: "q" }, 5], ADESSO).voci.length, 0);

console.log("prova_fusione: tutto bene");
