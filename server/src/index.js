import { community, resultPage } from "./community.js";
import { attest } from "./attest.js"; import { unb64, verify, hex } from "./der.js"; import { PROFILES, VERSION, score } from "./score.js"; import roots from "./roots.json" with { type: "json" }; import page from "./page.js";
class Refused extends Error { constructor(message, status = 400) { super(message); this.status = status; } }
const json = (o, status = 200, cache = "no-store") => new Response(JSON.stringify(o), { status, headers: { "content-type": "application/json", "cache-control": cache, "x-content-type-options": "nosniff" } });
const sha = async b => new Uint8Array(await crypto.subtle.digest("SHA-256", b)), MAX = 4_000_000;

/** Google's list of leaked attestation keys. If it can't be loaded, submissions are refused rather than trusted. */
async function revocations(env) {
  if (env.REVOKED) return JSON.parse(env.REVOKED); // tests
  const r = await fetch("https://android.googleapis.com/attestation/status", { cf: { cacheTtl: 21600, cacheEverything: true } }); if (!r.ok) throw new Refused("Could not check for revoked keys. Try again later", 503); return (await r.json()).entries;
}
async function body(req) {
  if (+req.headers.get("content-length") > MAX) throw new Refused("Too large", 413); const chunks = []; let n = 0;
  for await (const c of req.body ?? []) { n += c.length; if (n > MAX) throw new Refused("Too large", 413); chunks.push(c); }
  try { return JSON.parse(await new Blob(chunks).text()); } catch { throw new Refused("Malformed request"); }
}
async function submit(req, env) {
  const b = await body(req); if (typeof b?.nonce !== "string" || typeof b.payload !== "string" || typeof b.signature !== "string" || !Array.isArray(b.chain)) throw new Refused("Malformed request");
  const now = Date.now(), used = await env.DB.prepare("DELETE FROM nonces WHERE nonce = ? AND expires > ? RETURNING nonce").bind(b.nonce, now).first(); if (!used) throw new Refused("This submission expired. Try again");
  let who, d, s;
  try {
    const revoked = await revocations(env), trusted = (env.TEST_ROOT ? [env.TEST_ROOT] : roots).map(unb64), data = unb64(b.payload);
    who = await attest(b.chain.map(unb64), { challenge: await sha(new TextEncoder().encode(b.nonce)), pkg: env.PACKAGE, signers: env.SIGNERS.split(",").map(x => x.trim().toLowerCase()).filter(Boolean), roots: trusted, revoked, now });
    if (!await verify(who.spki, "1.2.840.10045.4.3.2", unb64(b.signature), data)) throw new Error("The result was changed after it was signed");
    d = JSON.parse(new TextDecoder().decode(data)); if (who.model !== null && who.model !== d.model) throw new Error("The phone model does not match"); s = score(d);
  } catch (e) { throw e instanceof Refused ? e : new Refused(e instanceof SyntaxError || e instanceof TypeError || e.name === "InvalidCharacterError" || e.name === "DataError" ? "Malformed request" : e.message); }
  if (d.publicSummary === true) {
    if (d.pilot !== undefined && (typeof d.pilot !== "string" || !/^[0-9a-f]{12}$/.test(d.pilot))) throw new Refused("Invalid pilot code");
    if (d.region !== undefined && !["Africa","Asia","Europe","North America","South America","Oceania"].includes(d.region)) throw new Refused("Invalid region");
    if (d.maker !== undefined && (typeof d.maker !== "string" || d.maker.length > 60)) throw new Refused("Invalid manufacturer");
    if (d.meanW !== undefined && (!Number.isFinite(d.meanW) || d.meanW <= 0 || d.meanW > 100)) throw new Refused("Invalid power");
  }
  if (d.publicSummary === true && (typeof d.soc !== "string" || d.soc.length > 100 || !Number.isInteger(d.ramMb) || d.ramMb < 0 || d.ramMb > 1048576)) throw new Refused("Invalid hardware details");
  const day = new Date(now).toISOString().slice(0, 10), q = await env.DB.prepare("INSERT INTO quota VALUES (?, ?, 1) ON CONFLICT DO UPDATE SET n = n + 1 RETURNING n").bind(hex(await sha(new TextEncoder().encode(day + who.issuer))), day).first();
  if (q.n > 20) throw new Refused("Too many submissions today", 429);
  const r = await env.DB.prepare("INSERT INTO results VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT DO NOTHING").bind(d.run, d.profile, d.scoreVersion, d.model, who.model !== null ? 1 : 0, d.storageGb, d.android, d.build, d.app, d.day, s.score, s.performance, s.endurance, s.stability, d.runtimeMin, JSON.stringify(d.samples.length > 600 ? { ...d, samples: d.samples.filter((_, i) => i % Math.ceil(d.samples.length / 600) === 0) } : d)).run();
  if (!r.meta.changes) throw new Refused("This result was already submitted", 409); return json(s, 201);
}
async function models(env, profile) {
  if (!Object.hasOwn(PROFILES, profile)) throw new Refused("Unknown profile");
  const q = await env.DB.prepare(`WITH r AS (SELECT *, ROW_NUMBER() OVER (PARTITION BY model, storage_gb ORDER BY score) AS i, COUNT(*) OVER (PARTITION BY model, storage_gb) AS n FROM results WHERE profile = ? AND score_version = ?)
    SELECT model, storage_gb AS storageGb, n AS results, CAST(ROUND(AVG(CASE WHEN i IN ((n + 1) / 2, (n + 2) / 2) THEN score END)) AS INTEGER) AS median, MAX(score) AS best, AVG(runtime_min) AS runtimeMin, AVG(stability) AS stability
    FROM r GROUP BY model, storage_gb ORDER BY median DESC LIMIT 200`).bind(profile, VERSION).all(); return q.results;
}
export default {
  async fetch(req, env) {
    try {
      const u = new URL(req.url), at = `${req.method} ${u.pathname}`;
      if (at === "POST /v1/nonce") { const nonce = hex(crypto.getRandomValues(new Uint8Array(24))); await env.DB.prepare("INSERT INTO nonces VALUES (?, ?)").bind(nonce, Date.now() + 600_000).run(); return json({ nonce }); }
      if (at === "POST /v1/results") return await submit(req, env);
      if (at === "GET /v1/models") return json({ scoreVersion: VERSION, models: await models(env, u.searchParams.get("profile") ?? "TORTURE") }, 200, "public, max-age=60");
      if (at === "GET /v1/community" || (req.method === "GET" && u.pathname.startsWith("/result/"))) {
        const p = u.searchParams.get("profile") ?? "TORTURE";
        if (!Object.hasOwn(PROFILES, p)) throw new Refused("Invalid profile");
        if (at === "GET /v1/community") return json({version: VERSION, results: await community(env.DB,p,VERSION)},200,"public, max-age=60");
        const id = u.pathname.slice(8);
        if (!/^[0-9a-f]{32}$/.test(id)) throw new Refused("Unknown result",404);
        const [row] = await community(env.DB,p,VERSION,id);
        if (!row) throw new Refused("Unknown result",404);
        return new Response(resultPage({...row,profile:p}), { headers: {"content-type":"text/html; charset=utf-8","content-security-policy":"default-src 'none'; style-src 'unsafe-inline'"} });
      }
      if (at === "GET /") { const p = u.searchParams.get("profile") ?? "TORTURE"; return new Response(page(p, PROFILES, await models(env, p)), { headers: { "content-type": "text/html; charset=utf-8", "cache-control": "public, max-age=60", "content-security-policy": "default-src 'none'; style-src 'unsafe-inline'" } }); }
      return json({ error: "Not found" }, 404);
    } catch (e) { if (e instanceof Refused) return json({ error: e.message }, e.status); console.error(e.stack); return json({ error: "Something went wrong on the server" }, 500); }
  },
  async scheduled(_, env) { await env.DB.batch([env.DB.prepare("DELETE FROM nonces WHERE expires < ?").bind(Date.now()), env.DB.prepare("DELETE FROM quota WHERE day < ?").bind(new Date(Date.now() - 864e5).toISOString().slice(0, 10))]); },
};
