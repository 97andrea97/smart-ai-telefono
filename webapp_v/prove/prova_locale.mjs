// Prova del Worker acceso in locale (wrangler dev --local, database vuoto):
//   node prove/prova_locale.mjs http://127.0.0.1:8787
// La password di prova nasce a caso qui e non si stampa. Da usare solo su un database locale vuoto.
import assert from "node:assert/strict";
import { segretoNuovo } from "../worker/password.js";

const BASE = process.argv[2] || "http://127.0.0.1:8787";
let cookie = "";

async function chiama(metodo, percorso, dati, altre = {}) {
  const h = { Origin: BASE, ...altre };
  if (cookie && !h.Authorization) h.Cookie = cookie;
  if (dati !== undefined) h["Content-Type"] = "application/json";
  const r = await fetch(BASE + percorso, { method: metodo, headers: h, body: dati === undefined ? undefined : JSON.stringify(dati) });
  const sc = r.headers.get("set-cookie");
  return { r, j: await r.json().catch(() => null), sc };
}

// pagina con CSP stretta
const p = await fetch(BASE + "/");
assert.equal(p.status, 200);
const csp = p.headers.get("content-security-policy");
assert.match(csp, /default-src 'none'/);
assert.match(csp, /script-src 'sha256-/);
assert.ok(!csp.includes("unsafe-inline"));

let x = await chiama("GET", "/api/stato");
assert.deepEqual(x.j, { impostata: false, entrato: false });

// senza accesso niente lista
x = await chiama("POST", "/api/sinc", { voci: [] });
assert.equal(x.r.status, 401);

// impostazione: una volta sola
const pw = segretoNuovo();
x = await chiama("POST", "/api/imposta", { password: "corta" });
assert.equal(x.r.status, 400);
x = await chiama("POST", "/api/imposta", { password: pw });
assert.equal(x.r.status, 200);
x = await chiama("POST", "/api/imposta", { password: segretoNuovo() });
assert.equal(x.r.status, 403, "la rotta di impostazione deve essere chiusa");

// richiesta col cookie da un'altra origine: rifiutata
x = await chiama("POST", "/api/entra", { password: pw }, { Origin: "https://altro.example" });
assert.equal(x.r.status, 403);

// entra: cookie HttpOnly Secure SameSite=Strict
x = await chiama("POST", "/api/entra", { password: pw });
assert.equal(x.r.status, 200);
assert.match(x.sc, /HttpOnly/);
assert.match(x.sc, /Secure/);
assert.match(x.sc, /SameSite=Strict/);
cookie = x.sc.split(";")[0];

// lista: aggiungi, modifica, togli
const ora = Date.now();
x = await chiama("POST", "/api/sinc", { voci: [{ id: "prova1", testo: "latte", tipo: "spesa", fatta: false, aggiornato_il: ora }] });
assert.equal(x.j.voci.length, 1);
x = await chiama("POST", "/api/sinc", { voci: [{ id: "prova1", testo: "latte", tipo: "spesa", fatta: true, aggiornato_il: ora + 1 }] });
assert.equal(x.j.voci[0].fatta, true);
x = await chiama("POST", "/api/sinc", { voci: [{ id: "prova1", testo: "latte", tipo: "spesa", fatta: false, aggiornato_il: ora - 5 }] });
assert.equal(x.j.voci[0].fatta, true, "una modifica vecchia non vince");

// token del dispositivo: creato dalla pagina, poi usato senza cookie
x = await chiama("POST", "/api/dispositivi", { nome: "prova" });
const token = x.j.token;
assert.match(token, /^[A-Za-z0-9_-]{43}$/);
x = await chiama("POST", "/api/sinc", { voci: [{ id: "prova1", testo: "latte", tipo: "spesa", tolta: true, aggiornato_il: ora + 2 }] }, { Authorization: "Bearer " + token, Origin: "" });
assert.equal(x.r.status, 200);
assert.equal(x.j.voci[0].tolta, true);
x = await chiama("POST", "/api/dispositivi", { nome: "x" }, { Authorization: "Bearer " + token });
assert.equal(x.r.status, 403, "un dispositivo non crea altri token");
x = await chiama("POST", "/api/sinc", { voci: [] }, { Authorization: "Bearer " + segretoNuovo() });
assert.equal(x.r.status, 401);

// revoca
x = await chiama("GET", "/api/dispositivi");
assert.equal(x.j.dispositivi.length, 1);
await chiama("POST", "/api/dispositivi/revoca", { id: x.j.dispositivi[0].id });
x = await chiama("POST", "/api/sinc", { voci: [] }, { Authorization: "Bearer " + token });
assert.equal(x.r.status, 401, "token revocato");

// esci
await chiama("POST", "/api/esci", {});
x = await chiama("POST", "/api/sinc", { voci: [] });
assert.equal(x.r.status, 401);
cookie = "";

// limite tentativi: dopo 5 errori anche la password giusta aspetta
for (let i = 0; i < 5; i++) assert.equal((await chiama("POST", "/api/entra", { password: "sbagliata-" + i })).r.status, 401);
x = await chiama("POST", "/api/entra", { password: pw });
assert.equal(x.r.status, 429);

console.log("prova_locale: tutto bene");
