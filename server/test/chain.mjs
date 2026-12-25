// Makes synthetic attestation chains, so every check can be tested without a phone.
import { createSign, generateKeyPairSync, createHash } from "node:crypto";
const len = n => n < 128 ? [n] : n < 256 ? [129, n] : [130, n >> 8, n & 255];
const tlv = (t, ...b) => { const x = Buffer.concat(b.map(v => Buffer.from(v))); return Buffer.concat([Buffer.from([].concat(t)), Buffer.from(len(x.length)), x]); };
const seq = (...b) => tlv(48, ...b), set = (...b) => tlv(49, ...b), oct = b => tlv(4, b), en = n => tlv(10, [n]), num = n => tlv(2, typeof n === "number" ? [n] : n);
const oid = s => { const [a, b, ...r] = s.split(".").map(Number), o = [a * 40 + b]; for (let x of r) { const p = [x & 127]; while (x >>= 7) p.unshift(x & 127 | 128); o.push(...p); } return tlv(6, o); };
const ctx = (n, b) => tlv(n < 31 ? 160 + n : [191, 128 | n >> 7, n & 127], b);
const name = s => seq(set(seq(oid("2.5.4.3"), tlv(12, Buffer.from(s))))), time = s => tlv(24, Buffer.from(s));
const ALG = seq(oid("1.2.840.10045.4.3.2")), pair = () => { const k = generateKeyPairSync("ec", { namedCurve: "P-256" }); return { key: k.privateKey, spki: k.publicKey.export({ type: "spki", format: "der" }) }; };
const sign = (key, d) => createSign("SHA256").update(d).sign(key);
function make({ serial, issuer, subject, spki, by, exts, end = "20480101000000Z" }) { const tbs = seq(tlv(160, num(2)), num(Buffer.from([serial])), ALG, name(issuer), seq(time("19700101000000Z"), time(end)), name(subject), spki, tlv(163, seq(...exts.map(([o, v]) => seq(oid(o), oct(v)))))); return seq(tbs, ALG, tlv(3, [0], sign(by, tbs))); }
export const DIGEST = createHash("sha256").update("signer").digest(), CA = ["2.5.29.19", seq(tlv(1, [255]))], EXT = "1.3.6.1.4.1.11129.2.1.17";
export const root = pair(); const mid = pair();
export function phone(nonce, o = {}) {
  const leaf = pair(), rec = seq(num(o.level === 0 ? 4 : 200 - 100), en(o.level ?? 1), num(100), en(o.level ?? 1), oct(createHash("sha256").update(nonce).digest()), oct([]),
    seq(ctx(709, oct(seq(set(seq(oct(Buffer.from(o.pkg ?? "app.flatline")), num(2))), set(oct(o.digest ?? DIGEST)))))),
    seq(ctx(1, set(num(2))), ctx(702, num(o.origin ?? 0)), ctx(704, seq(oct(Buffer.alloc(32)), tlv(1, [o.locked === false ? 0 : 255]), en(o.boot ?? 0), oct(Buffer.alloc(32)))), ...(o.model === null ? [] : [ctx(717, oct(Buffer.from(o.model ?? "SM-S948B")))])));
  const r = make({ serial: 1, issuer: "Root", subject: "Root", spki: root.spki, by: root.key, exts: [CA] }), m = make({ serial: 2, issuer: "Root", subject: "Mid", spki: mid.spki, by: o.badMid ? leaf.key : root.key, exts: o.midNotCa ? [] : [CA] });
  let chain = [make({ serial: 3, issuer: "Mid", subject: "Leaf", spki: leaf.spki, by: mid.key, exts: [[EXT, rec]], end: o.end }), m, r], key = leaf.key;
  if (o.extend) { const f = pair(); chain = [make({ serial: 4, issuer: "Leaf", subject: "Fake", spki: f.spki, by: leaf.key, exts: [[EXT, rec]] }), ...chain]; key = f.key; }
  return { chain, sign: d => sign(key, d) };
}
