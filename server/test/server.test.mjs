// Runs the real Worker and database locally.
import test, { after, before } from "node:test"; import assert from "node:assert/strict"; import { execFileSync, spawn } from "node:child_process"; import { mkdtempSync, readFileSync, rmSync } from "node:fs"; import { tmpdir } from "node:os"; import { join } from "node:path"; import { DIGEST, phone, root } from "./chain.mjs";
import { fileURLToPath } from "node:url";
const dir = fileURLToPath(new URL("..", import.meta.url)), state = mkdtempSync(join(tmpdir(), "flatline-")), port = 8791, at = `http://127.0.0.1:${port}`, { cases } = JSON.parse(readFileSync(new URL("./fixture.json", import.meta.url))), bin = join(dir, "node_modules/wrangler/bin/wrangler.js"); let dev, log = "";
before(async () => {
  execFileSync(process.execPath, [bin, "d1", "migrations", "apply", "DB", "--local", "--persist-to", state], { cwd: dir, env: { ...process.env, CI: "1" } });
  dev = spawn(process.execPath, [bin, "dev", "--local", "--port", port, "--persist-to", state, "--var", `TEST_ROOT:${root.spki.toString("base64")}`, "--var", "REVOKED:{}", "--var", `SIGNERS:${DIGEST.toString("hex")}`], { cwd: dir, windowsHide: true, detached: process.platform !== "win32", env: { ...process.env, CI: "1" } }); dev.stdout.on("data", d => log += d); dev.stderr.on("data", d => log += d);
  for (let i = 0; i < 100; i++) { try { if ((await fetch(at + "/v1/models")).ok) return; } catch {} await new Promise(r => setTimeout(r, 300)); } throw new Error("Server did not start: " + log);
});
after(() => {
  if (dev?.pid && dev.exitCode === null && !dev.signalCode) {
    try {
      if (process.platform === "win32") {
        execFileSync("taskkill.exe", ["/pid", String(dev.pid), "/T", "/F"], {windowsHide:true});
      } else process.kill(-dev.pid);
    } catch (err) { if (err.code !== "ESRCH") throw err; }
  }
  rmSync(state, { recursive: true, force: true, maxRetries: 5 });
});
const post = async (p, b) => { const r = await fetch(at + p, { method: "POST", body: typeof b === "string" ? b : JSON.stringify(b) }); return [r.status, await r.json()]; };
async function send(d, o = {}) { const { nonce } = (await post("/v1/nonce", {}))[1], p = phone(nonce, o), data = Buffer.from(JSON.stringify(d)); const b = { nonce, payload: data.toString("base64"), signature: p.sign(data).toString("base64"), chain: p.chain.map(c => c.toString("base64")) }; o.change?.(b); return [...await post("/v1/results", b), b]; }
const run = (i, f = 1) => { const d = structuredClone(cases[0].payload); d.run = String(i).padStart(32, "0"); d.measures.forEach(m => { if (m[1] === "cpu_multi") m[2] *= f; }); return d; };

test("accepts a result once", async () => { const [st, r, b] = await send(run(1)); assert.equal(st, 201, JSON.stringify(r)); assert.ok(Math.abs(r.score - cases[0].score) <= 1); assert.match((await post("/v1/results", b))[1].error, /expired/); assert.equal((await send(run(1)))[0], 409); });
test("refuses tampering and other models", async () => {
  assert.match((await send(run(2), { change: b => b.payload = Buffer.from(JSON.stringify(run(2, 3))).toString("base64") }))[1].error, /changed after it was signed/); assert.match((await send(run(3), { model: "SM-S901B" }))[1].error, /model does not match/); assert.match((await send(run(4), { locked: false }))[1].error, /unlocked/);
  for (const b of ["{", "null", "[]", JSON.stringify({ nonce: "x", payload: "", signature: "", chain: [] })]) assert.equal((await post("/v1/results", b))[0], 400); assert.match((await send(run(5), { change: b => b.chain[0] = "%%%" }))[1].error, /Malformed/); assert.equal((await post("/v1/results", "x".repeat(4_100_000)))[0], 413);
});
test("ranks by median", async () => {
  await send(run(6, .5)); await send(run(7, 2)); const m = (await (await fetch(at + "/v1/models?profile=TORTURE")).json()).models; assert.equal(m.length, 1); assert.equal(m[0].results, 3); assert.ok(m[0].best > m[0].median); assert.ok(Math.abs(m[0].median - cases[0].score) <= 1);
  assert.equal((await (await fetch(at + "/v1/models?profile=GAMING")).json()).models.length, 0); assert.equal((await fetch(at + "/v1/models?profile=__proto__")).status, 400); const h = await (await fetch(at + "/")).text(); assert.match(h, /Galaxy S26 Ultra · 512 GB/); assert.equal((await fetch(at + "/x")).status, 404);
});
test("only explicitly shared summaries have public pages", async () => {
  const details = Object.assign(run(14), {publicSummary:true,soc:"Example",ramMb:12000,region:"Europe",pilot:"012345abcdef",maker:"Test",meanW:5.5});
  assert.equal((await send(details))[0],201);
  const list = await (await fetch(at+"/v1/community")).json();
  assert.equal(list.results.length,1);
  assert.equal(list.results[0].percentile,100);
  assert.equal(list.results[0].chip,"Example");
  assert.equal(list.results[0].pilot,"012345abcdef");
  assert.equal(list.results[0].region,"Europe");
  assert.equal(list.results[0].meanW,5.5);
  assert.ok(!("payload" in list.results[0]));
  assert.equal((await fetch(at+"/result/"+run(1).run)).status,404);
  assert.equal((await fetch(at+"/result/"+details.run)).status,200);
  assert.equal((await fetch(at+"/result/"+details.run+"?profile=VIDEO")).status,404);
});
test("limits submissions per day", async () => { let last; for (let i = 20; i < 45; i++) { last = await send(run(i)); if (last[0] === 429) break; } assert.equal(last[0], 429); });
