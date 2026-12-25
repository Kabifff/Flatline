// Android key attestation: proof, signed by the phone's security chip, that a key was made by this app on a locked phone.
import { cert, hex, int, kids, read, same, text, verify } from "./der.js";
const EXT = "1.3.6.1.4.1.11129.2.1.17";
const need = (ok, why) => { if (!ok) throw new Error(why); };

function fields(list) { const m = new Map(); for (const k of kids(list)) if (k.cls === 2) { need(!m.has(k.tag), "Repeated attestation field"); m.set(k.tag, read(k.body)); } return m; }

/**
 * chain: DER certificates, leaf first. roots: trusted public keys as DER. revoked: map of serial to status.
 * Returns { spki, model, issuer }.
 */
export async function attest(chain, { challenge, pkg, signers, roots, revoked, now = Date.now() }) {
  need(chain.length >= 2 && chain.length <= 6, "Unexpected certificate chain"); const c = chain.map(cert);
  for (let i = 0; i < c.length; i++) {
    const up = c[i + 1] ?? c[i];
    need(same(c[i].issuer, up.subject), "Certificates do not form a chain"); need(await verify(up.spki, c[i].alg, c[i].sig, c[i].tbs), "A certificate has a bad signature");
    need(!revoked[c[i].serial], "This phone's attestation key was revoked");
    need(c[i].notBefore <= now + 864e5 && now <= c[i].notAfter, "A certificate has expired");
    if (i) { // only real authorities may issue
      const bc = c[i].exts["2.5.29.19"]; need(bc && kids(read(bc))[0]?.tag === 1 && kids(read(bc))[0].body[0], "A certificate is not an authority");
      // Someone could use an attested key to sign a forged attestation below it, so the record may only appear in the leaf.
      need(!(EXT in c[i].exts), "Attestation in the wrong certificate");
    }
  }
  need(roots.some(r => same(r, c[c.length - 1].spki)), "Not signed by Google's attestation root");
  need(EXT in c[0].exts, "No attestation record");
  const k = kids(read(c[0].exts[EXT])); need(int(k[1]) >= 1 && int(k[3]) >= 1, "The key is not held in secure hardware");
  need(same(k[4].body, challenge), "Attestation is for another request");
  const soft = fields(k[6]), hard = fields(k[7]);
  need(hard.has(1) && kids(hard.get(1)).some(x => int(x) === 2), "Key cannot sign"); need(hard.has(702) && int(hard.get(702)) === 0, "Key was imported, not generated");
  need(hard.has(704), "Boot state is missing"); const boot = kids(hard.get(704)); need(boot[1].body[0] && int(boot[2]) === 0, "The phone is unlocked or runs modified software");
  need(soft.has(709), "App identity is missing"); const [packages, digests] = kids(read(soft.get(709).body)).map(kids);
  need(packages.length === 1 && text(kids(packages[0])[0]) === pkg, "Not signed by the Flatline app"); need(digests.length === 1 && signers.includes(hex(digests[0].body)), "Not an official build of Flatline");
  return { spki: c[0].spki, model: hard.has(717) ? text(hard.get(717)) : null, issuer: c[1].serial };
}
