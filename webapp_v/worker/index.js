// Worker "v-lista": la lista della V vista e modificata da qualunque dispositivo.
// Accesso: password di Andrea (impostata una volta sola, se ne salva l'impronta) per la pagina; token per il telefono.
import PAGINA from "./pagina.html";
import { fondi, MAX_VOCI } from "./fusione.js";
import { impronta, verifica, segretoNuovo, hash } from "./password.js";

const COOKIE = "__Host-v_sessione";
const DURATA_SESSIONE = 14 * 24 * 3600 * 1000;
const FINESTRA = 15 * 60 * 1000; // tentativi falliti contati per 15 minuti
const MAX_PER_INDIRIZZO = 5;
const MAX_TUTTI = 20;
const MAX_CORPO = 512 * 1024;

const SICUREZZA = {
  "X-Content-Type-Options": "nosniff",
  "Referrer-Policy": "no-referrer",
  "Cache-Control": "no-store",
  "Cross-Origin-Opener-Policy": "same-origin",
  "Cross-Origin-Resource-Policy": "same-origin",
  "Permissions-Policy": "camera=(), microphone=(), geolocation=()",
  "Strict-Transport-Security": "max-age=31536000",
};

function json(dati, stato = 200, altre = {}) {
  return new Response(JSON.stringify(dati), {
    status: stato,
    headers: { "Content-Type": "application/json; charset=utf-8", ...SICUREZZA, ...altre },
  });
}

async function sha256b64(s) {
  const d = new Uint8Array(await crypto.subtle.digest("SHA-256", new TextEncoder().encode(s)));
  let r = "";
  for (const x of d) r += String.fromCharCode(x);
  return btoa(r);
}

// CSP con l'hash dello script e dello stile che stanno nella pagina: niente 'unsafe-inline', niente risorse esterne.
let cspPronta = null;
async function csp() {
  if (cspPronta) return cspPronta;
  const script = PAGINA.match(/<script>([\s\S]*?)<\/script>/)[1];
  const stile = PAGINA.match(/<style>([\s\S]*?)<\/style>/)[1];
  cspPronta = [
    "default-src 'none'",
    `script-src 'sha256-${await sha256b64(script)}'`,
    `style-src 'sha256-${await sha256b64(stile)}'`,
    "connect-src 'self'",
    "img-src 'self' data:",
    "form-action 'none'",
    "frame-ancestors 'none'",
    "base-uri 'none'",
  ].join("; ");
  return cspPronta;
}

async function corpo(req) {
  const t = await req.text();
  if (t.length > MAX_CORPO) throw new Error("troppo");
  return t ? JSON.parse(t) : {};
}

function leggiCookie(req) {
  const c = req.headers.get("Cookie") || "";
  for (const p of c.split(";")) {
    const [k, ...v] = p.trim().split("=");
    if (k === COOKIE) return v.join("=");
  }
  return null;
}

/** Chi chiama: { tipo: "pagina"|"dispositivo", impronta } o null. */
async function chi(req, env) {
  const a = req.headers.get("Authorization") || "";
  let segreto = null, tipo = null;
  if (a.startsWith("Bearer ")) { segreto = a.slice(7).trim(); tipo = "dispositivo"; }
  else { segreto = leggiCookie(req); tipo = "pagina"; }
  if (!segreto || segreto.length > 100) return null;
  const h = await hash(segreto);
  const r = await env.DB.prepare("SELECT tipo, scade FROM accessi WHERE impronta = ?").bind(h).first();
  if (!r || r.tipo !== tipo) return null;
  if (r.scade !== null && r.scade < Date.now()) {
    await env.DB.prepare("DELETE FROM accessi WHERE impronta = ?").bind(h).run();
    return null;
  }
  return { tipo, impronta: h };
}

/** Le richieste della pagina col cookie devono venire dalla pagina stessa. */
function stessaOrigine(req) {
  return req.headers.get("Origin") === new URL(req.url).origin;
}

async function bloccato(env, ip) {
  const da = Date.now() - FINESTRA;
  const r = await env.DB.prepare("SELECT chi, conta FROM tentativi WHERE chi IN (?, 'tutti') AND dal > ?").bind(ip, da).all();
  for (const t of r.results) if (t.conta >= (t.chi === "tutti" ? MAX_TUTTI : MAX_PER_INDIRIZZO)) return true;
  return false;
}

async function fallito(env, ip) {
  const ora = Date.now(), da = ora - FINESTRA;
  const sql = "INSERT INTO tentativi (chi, conta, dal) VALUES (?, 1, ?) ON CONFLICT(chi) DO UPDATE SET " +
    "conta = CASE WHEN tentativi.dal > ? THEN tentativi.conta + 1 ELSE 1 END, " +
    "dal = CASE WHEN tentativi.dal > ? THEN tentativi.dal ELSE excluded.dal END";
  await env.DB.batch([
    env.DB.prepare(sql).bind(ip, ora, da, da),
    env.DB.prepare(sql).bind("tutti", ora, da, da),
  ]);
}

async function nuovoAccesso(env, tipo, nome, scade) {
  const s = segretoNuovo();
  await env.DB.prepare("INSERT INTO accessi (impronta, tipo, nome, creato, scade) VALUES (?, ?, ?, ?, ?)")
    .bind(await hash(s), tipo, nome, Date.now(), scade).run();
  return s;
}

function daRiga(r) {
  return { id: r.id, testo: r.testo, tipo: r.tipo, scadenza: r.scadenza, ora: r.ora, fatta: !!r.fatta, tolta: !!r.tolta, aggiornato_il: r.aggiornato_il };
}

async function sincronizza(env, arrivate) {
  if (!Array.isArray(arrivate) || arrivate.length > MAX_VOCI) return json({ errore: "voci non valide" }, 400);
  const presenti = (await env.DB.prepare("SELECT * FROM voci").all()).results.map(daRiga);
  const { voci, cambiate } = fondi(presenti, arrivate);
  if (voci.length > MAX_VOCI) return json({ errore: "lista piena" }, 400);
  if (cambiate.length) {
    // Anche nel database vince solo un tempo piu' recente: due sincronizzazioni insieme non si pestano.
    const sql = "INSERT INTO voci (id, testo, tipo, scadenza, ora, fatta, tolta, aggiornato_il) VALUES (?, ?, ?, ?, ?, ?, ?, ?) " +
      "ON CONFLICT(id) DO UPDATE SET testo = excluded.testo, tipo = excluded.tipo, scadenza = excluded.scadenza, ora = excluded.ora, " +
      "fatta = excluded.fatta, tolta = excluded.tolta, aggiornato_il = excluded.aggiornato_il " +
      "WHERE excluded.aggiornato_il >= voci.aggiornato_il";
    await env.DB.batch(cambiate.map((v) => env.DB.prepare(sql)
      .bind(v.id, v.testo, v.tipo, v.scadenza, v.ora, v.fatta ? 1 : 0, v.tolta ? 1 : 0, v.aggiornato_il)));
  }
  const dopo = (await env.DB.prepare("SELECT * FROM voci").all()).results.map(daRiga);
  return json({ voci: dopo, adesso: Date.now() });
}

async function api(req, env, url) {
  const p = url.pathname, m = req.method;
  const ip = req.headers.get("CF-Connecting-IP") || "locale";

  if (p === "/api/stato" && m === "GET") {
    const imp = await env.DB.prepare("SELECT 1 FROM impostazioni WHERE chiave = 'password'").first();
    return json({ impostata: !!imp, entrato: !!(await chi(req, env)) });
  }

  if (m !== "GET" && req.headers.get("Authorization") === null && !stessaOrigine(req)) return json({ errore: "origine" }, 403);

  if (p === "/api/imposta" && m === "POST") {
    const { password } = await corpo(req);
    if (typeof password !== "string" || password.length < 10 || password.length > 200) return json({ errore: "password da 10 a 200 caratteri" }, 400);
    // Una volta sola: se la riga c'e' gia' l'inserimento non fa niente e la rotta resta chiusa.
    const r = await env.DB.prepare("INSERT INTO impostazioni (chiave, valore) VALUES ('password', ?) ON CONFLICT(chiave) DO NOTHING")
      .bind(JSON.stringify(await impronta(password))).run();
    if (!r.meta.changes) return json({ errore: "gia' impostata" }, 403);
    return json({ ok: true });
  }

  if (p === "/api/entra" && m === "POST") {
    if (await bloccato(env, ip)) return json({ errore: "troppi tentativi, riprova fra 15 minuti" }, 429);
    const { password } = await corpo(req);
    const r = await env.DB.prepare("SELECT valore FROM impostazioni WHERE chiave = 'password'").first();
    if (!r || !(await verifica(password, JSON.parse(r.valore)))) {
      await fallito(env, ip);
      return json({ errore: "password errata" }, 401);
    }
    await env.DB.prepare("DELETE FROM tentativi WHERE chi = ?").bind(ip).run();
    const s = await nuovoAccesso(env, "pagina", "", Date.now() + DURATA_SESSIONE);
    return json({ ok: true }, 200, {
      "Set-Cookie": `${COOKIE}=${s}; Path=/; HttpOnly; Secure; SameSite=Strict; Max-Age=${DURATA_SESSIONE / 1000}`,
    });
  }

  const io = await chi(req, env);
  if (!io) return json({ errore: "non entrato" }, 401);

  if (p === "/api/sinc" && m === "POST") return sincronizza(env, (await corpo(req)).voci);

  if (p === "/api/esci" && m === "POST") {
    await env.DB.prepare("DELETE FROM accessi WHERE impronta = ?").bind(io.impronta).run();
    return json({ ok: true }, 200, { "Set-Cookie": `${COOKIE}=; Path=/; HttpOnly; Secure; SameSite=Strict; Max-Age=0` });
  }

  // Token dei dispositivi: li gestisce solo la pagina, non un altro dispositivo.
  if (p.startsWith("/api/dispositivi") && io.tipo !== "pagina") return json({ errore: "solo dalla pagina" }, 403);
  if (p === "/api/dispositivi" && m === "GET") {
    const r = await env.DB.prepare("SELECT substr(impronta, 1, 12) AS id, nome, creato FROM accessi WHERE tipo = 'dispositivo' ORDER BY creato").all();
    return json({ dispositivi: r.results });
  }
  if (p === "/api/dispositivi" && m === "POST") {
    const nome = String((await corpo(req)).nome || "").trim().slice(0, 40) || "telefono";
    const token = await nuovoAccesso(env, "dispositivo", nome, null);
    return json({ token }); // mostrato una volta sola: qui se ne tiene solo l'hash
  }
  if (p === "/api/dispositivi/revoca" && m === "POST") {
    const id = String((await corpo(req)).id || "");
    if (!/^[0-9a-f]{12}$/.test(id)) return json({ errore: "id" }, 400);
    await env.DB.prepare("DELETE FROM accessi WHERE tipo = 'dispositivo' AND substr(impronta, 1, 12) = ?").bind(id).run();
    return json({ ok: true });
  }
  return json({ errore: "non trovato" }, 404);
}

export default {
  async fetch(req, env) {
    const url = new URL(req.url);
    try {
      if (url.pathname.startsWith("/api/")) return await api(req, env, url);
      if (url.pathname === "/" && (req.method === "GET" || req.method === "HEAD")) {
        return new Response(PAGINA, {
          headers: { "Content-Type": "text/html; charset=utf-8", "Content-Security-Policy": await csp(), "X-Frame-Options": "DENY", ...SICUREZZA },
        });
      }
      return new Response("Non trovato", { status: 404, headers: SICUREZZA });
    } catch (e) {
      return json({ errore: "richiesta non valida" }, 400);
    }
  },
};
