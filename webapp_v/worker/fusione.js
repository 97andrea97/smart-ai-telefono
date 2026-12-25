// Fusione della lista fra telefono e webapp. La stessa regola e' in Lista.java (app): se cambia qui, cambia la'.
// Una voce: { id, testo, tipo ("spesa"|"cosa"), scadenza ("aaaa-mm-gg"|null), ora ("hh:mm"|null), fatta, tolta, aggiornato_il (ms) }.
// Vince l'ultima modifica (aggiornato_il piu' grande). A pari tempo vince la chiave piu' grande, con "tolta" in testa:
// cosi' le due parti arrivano sempre allo stesso risultato e una cancellazione non torna indietro.

export const MAX_VOCI = 1000;
const ANTICIPO_MAX = 5 * 60 * 1000; // un orologio avanti di piu' di 5 minuti non vince per sempre

/** La voce ripulita, o null se non e' valida. `adesso` serve a tagliare i tempi nel futuro. */
export function valida(v, adesso = Date.now()) {
  if (!v || typeof v !== "object") return null;
  const id = typeof v.id === "string" ? v.id : "";
  if (!/^[A-Za-z0-9_-]{1,40}$/.test(id)) return null;
  const testo = typeof v.testo === "string" ? v.testo.trim().slice(0, 200) : "";
  if (!testo) return null;
  let t = Number(v.aggiornato_il);
  if (!Number.isFinite(t) || t < 0) t = 0;
  t = Math.floor(t);
  if (t > adesso + ANTICIPO_MAX) t = adesso;
  return {
    id,
    testo,
    tipo: v.tipo === "spesa" ? "spesa" : "cosa",
    scadenza: typeof v.scadenza === "string" && /^\d{4}-\d{2}-\d{2}$/.test(v.scadenza) ? v.scadenza : null,
    ora: typeof v.ora === "string" && /^\d{2}:\d{2}$/.test(v.ora) ? v.ora : null,
    fatta: v.fatta === true || v.fatta === 1,
    tolta: v.tolta === true || v.tolta === 1,
    aggiornato_il: t,
  };
}

export function chiave(v) {
  return [v.tolta ? 1 : 0, v.fatta ? 1 : 0, v.testo, v.tipo, v.scadenza || "", v.ora || ""].join("\n");
}

/** true se `nuova` deve prendere il posto di `vecchia`. */
export function vince(vecchia, nuova) {
  if (!vecchia) return true;
  if (nuova.aggiornato_il !== vecchia.aggiornato_il) return nuova.aggiornato_il > vecchia.aggiornato_il;
  return chiave(nuova) > chiave(vecchia);
}

/** Fonde `arrivate` in `presenti`. Ritorna { voci: tutte dopo la fusione, cambiate: quelle arrivate che hanno vinto }. */
export function fondi(presenti, arrivate, adesso = Date.now()) {
  const m = new Map();
  for (const v of presenti) m.set(v.id, v);
  const cambiate = [];
  for (const grezza of arrivate || []) {
    const v = valida(grezza, adesso);
    if (!v) continue;
    if (vince(m.get(v.id), v)) {
      m.set(v.id, v);
      cambiate.push(v);
    }
  }
  return { voci: [...m.values()], cambiate };
}
