// node webapp_v/prove/prova_password.mjs : impronta PBKDF2 della password. La password di prova nasce a caso qui e non si stampa.
import assert from "node:assert/strict";
import { impronta, verifica, ITERAZIONI, uguali, segretoNuovo, hash, daB64 } from "../worker/password.js";

const pw = segretoNuovo();
const a = await impronta(pw);
const b = await impronta(pw);

assert.equal(a.alg, "PBKDF2-SHA256");
assert.equal(a.iterazioni, ITERAZIONI);
assert.equal(daB64(a.sale).length, 16);
assert.equal(daB64(a.impronta).length, 32);
assert.notEqual(a.sale, b.sale, "il sale deve cambiare ogni volta");
assert.notEqual(a.impronta, b.impronta);
assert.ok(!JSON.stringify(a).includes(pw), "la password non deve comparire nell'impronta salvata");

assert.equal(await verifica(pw, a), true);
assert.equal(await verifica(pw, b), true);
assert.equal(await verifica(pw + "x", a), false);
assert.equal(await verifica("", a), false);
assert.equal(await verifica(undefined, a), false);
assert.equal(await verifica(pw, null), false);

assert.equal(uguali(new Uint8Array([1, 2]), new Uint8Array([1, 2])), true);
assert.equal(uguali(new Uint8Array([1, 2]), new Uint8Array([1, 3])), false);
assert.equal(uguali(new Uint8Array([1]), new Uint8Array([1, 2])), false);

const t = segretoNuovo();
assert.match(t, /^[A-Za-z0-9_-]{43}$/);
assert.notEqual(t, segretoNuovo());
assert.match(await hash(t), /^[0-9a-f]{64}$/);
assert.equal(await hash(t), await hash(t));

console.log("prova_password: tutto bene");
