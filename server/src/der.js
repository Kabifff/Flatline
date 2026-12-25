// Just enough DER and X.509 to check an Android key attestation. Strict: anything unexpected throws.
export const hex = b => [...b].map(x => x.toString(16).padStart(2, "0")).join("");
export const unb64 = s => Uint8Array.from(atob(s), c => c.charCodeAt(0));
export const same = (a, b) => a.length === b.length && a.every((x, i) => x === b[i]);

/** Parses one element. Returns { cls, tag, built, body, raw, end }. */
export function read(b, at = 0) {
  const start = at, first = b[at++]; let tag = first & 31;
  if (first === undefined) throw new Error("DER: unexpected end");
  if (tag === 31) { tag = 0; let x, n = 0; do { x = b[at++]; if (x === undefined || ++n > 4) throw new Error("DER: bad tag"); tag = tag * 128 + (x & 127); } while (x & 128); }
  let len = b[at++]; if (len === undefined || len === 128) throw new Error("DER: bad length");
  if (len > 128) { let n = len & 127; if (n > 3) throw new Error("DER: too long"); len = 0; while (n--) len = len * 256 + b[at++]; }
  if (!(at + len <= b.length)) throw new Error("DER: truncated");
  return { cls: first >> 6, tag, built: !!(first & 32), body: b.subarray(at, at + len), raw: b.subarray(start, at + len), end: at + len };
}
export function kids(n) { const out = []; for (let at = 0; at < n.body.length;) { const k = read(n.body, at); out.push(k); at = k.end; } return out; }
export const int = n => { if (n.body.length > 6) throw new Error("DER: integer too large"); return n.body.reduce((a, x) => a * 256 + x, 0); };
export const text = n => new TextDecoder().decode(n.body);
export function oid(n) { const v = []; let x = 0; for (const c of n.body) { x = x * 128 + (c & 127); if (!(c & 128)) { v.push(x); x = 0; } } const a = Math.min(2, Math.floor(v[0] / 40)); return [a, v[0] - a * 40, ...v.slice(1)].join("."); }
const time = n => { const s = text(n), y = n.tag === 23 ? (+s.slice(0, 2) < 50 ? "20" : "19") + s.slice(0, 2) : s.slice(0, 4), r = n.tag === 23 ? s.slice(2) : s.slice(4); return Date.parse(`${y}-${r.slice(0, 2)}-${r.slice(2, 4)}T${r.slice(4, 6)}:${r.slice(6, 8)}:${r.slice(8, 10)}Z`); };

export function cert(bytes) {
  const top = read(bytes); if (top.end !== bytes.length || top.tag !== 16) throw new Error("Not a certificate");
  const [tbs, alg, sig, extra] = kids(top), f = kids(tbs), i = f[0].cls === 2 ? 1 : 0;
  if (extra || top.raw[0] !== 48 || sig.raw[0] !== 3 || !same(alg.raw, f[i + 1].raw)) throw new Error("Not a certificate");
  const serial = hex(f[i].body).replace(/^0+(?=.)/, ""), issuer = f[i + 2].raw, [nb, na] = kids(f[i + 3]).map(time), subject = f[i + 4].raw, spki = f[i + 5].raw, exts = {};
  for (const x of f.slice(i + 6)) if (x.cls === 2 && x.tag === 3) for (const e of kids(kids(x)[0])) { const p = kids(e), id = oid(p[0]); if (id in exts) throw new Error("Repeated extension"); exts[id] = p[p.length - 1].body; }
  if (sig.body[0] !== 0) throw new Error("Bad signature bits");
  return { tbs: tbs.raw, alg: oid(kids(alg)[0]), sig: sig.body.subarray(1), serial, issuer, subject, notBefore: nb, notAfter: na, spki, exts };
}

const CURVES = { "1.2.840.10045.3.1.7": ["P-256", 32], "1.3.132.0.34": ["P-384", 48], "1.3.132.0.35": ["P-521", 66] };
const HASH = { "1.2.840.10045.4.3.2": "SHA-256", "1.2.840.10045.4.3.3": "SHA-384", "1.2.840.10045.4.3.4": "SHA-512", "1.2.840.113549.1.1.11": "SHA-256", "1.2.840.113549.1.1.12": "SHA-384", "1.2.840.113549.1.1.13": "SHA-512" };
/** DER ECDSA signature to the fixed-width form WebCrypto wants. */
export function rawSig(der, size) {
  const out = new Uint8Array(size * 2), top = read(der), ns = kids(top); if (top.end !== der.length || der[0] !== 48 || ns.length !== 2) throw new Error("Bad signature");
  ns.forEach((n, i) => { let v = n.body; while (v.length > 1 && v[0] === 0) v = v.subarray(1); if (n.raw[0] !== 2 || v.length > size) throw new Error("Bad signature"); out.set(v, size * (i + 1) - v.length); }); return out;
}
/** Checks `sig` over `data` with the public key in `spki`; `alg` is the signature algorithm's OID. */
export async function verify(spki, alg, sig, data) {
  const hash = HASH[alg]; if (!hash) throw new Error("Unsupported signature algorithm " + alg);
  const id = kids(kids(read(spki))[0]);
  if (oid(id[0]) === "1.2.840.10045.2.1") {
    if (!alg.startsWith("1.2.840.10045")) return false;
    const c = CURVES[oid(id[1])]; if (!c) throw new Error("Unsupported curve");
    const k = await crypto.subtle.importKey("spki", spki, { name: "ECDSA", namedCurve: c[0] }, false, ["verify"]); return crypto.subtle.verify({ name: "ECDSA", hash }, k, rawSig(sig, c[1]), data);
  }
  if (!alg.startsWith("1.2.840.113549")) return false;
  const k = await crypto.subtle.importKey("spki", spki, { name: "RSASSA-PKCS1-v1_5", hash }, false, ["verify"]); return crypto.subtle.verify("RSASSA-PKCS1-v1_5", k, sig, data);
}
