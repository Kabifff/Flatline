// The scoring formula from the app's Scoring.kt, plus checks for results no real phone could produce.
// test/fixture.json is written by the app's own unit tests, so the two cannot drift apart unnoticed.
import metrics from "./metrics.json" with { type: "json" };
export const { version: VERSION, profiles: PROFILES } = metrics; const M = metrics.metrics;
const need = (ok, why) => { if (!ok) throw new Error(why); }; const fin = (x, lo, hi) => typeof x === "number" && Number.isFinite(x) && x >= lo && x <= hi;
const str = (x, n, re = /^[\x20-\x7e]*$/) => typeof x === "string" && x.length > 0 && x.length <= n && re.test(x);
const geo = xs => { xs = xs.filter(x => x[1] > 0); return Math.exp(xs.reduce((a, [v, w]) => a + Math.log(v) * w, 0) / xs.reduce((a, x) => a + x[1], 0)); };
const ratio = (m, v) => M[m].lower ? M[m].reference / v : v / M[m].reference;
function stability(v, lower) { const s = v.map(x => lower ? 1 / x : x).sort((a, b) => a - b), p = q => { const x = q * (s.length - 1), i = Math.floor(x); return s[i] + (s[Math.min(i + 1, s.length - 1)] - s[i]) * (x - i); }; return p(.05) / p(.95); }

export function score(d) {
  need(d && d.v === 1 && d.scoreVersion === VERSION, "Update the app: this scoring version is not accepted"); const P = PROFILES[d.profile]; need(P && Object.hasOwn(PROFILES, d.profile), "Unknown profile");
  need(str(d.run, 32, /^[0-9a-f]{32}$/) && str(d.day, 10, /^\d{4}-\d\d-\d\d$/) && str(d.model, 32) && str(d.android, 16) && str(d.build, 80) && str(d.app, 16) && fin(d.storageGb, 1, 8192), "Malformed result");
  need(d.errors === 0, "Results with wrong calculations are not ranked");
  need(fin(d.runtimeMin, 20, 6000) && fin(d.coolingMin, 0, 6000), "Impossible run time");
  need(Array.isArray(d.samples) && d.samples.length >= 15 && d.samples.length <= 8000 && Array.isArray(d.measures) && d.measures.length <= 60000, "Malformed result");
  let last = null, wh = 0;
  for (const s of d.samples) {
    need(Array.isArray(s) && s.length === 4 && fin(s[0], 0, 1e6) && fin(s[1], 0, 100) && fin(s[2], 0, 60) && fin(s[3], -20, 80), "Malformed samples");
    if (last) { need(s[0] > last[0] && s[0] - last[0] < 200, "The log has gaps"); need(s[1] <= last[1] + 1, "The battery level went up"); need(last[1] - s[1] <= 12, "The battery level jumped"); wh += (s[2] + last[2]) / 2 * (s[0] - last[0]) / 3600; }
    last = s;
  }
  need(d.samples[0][1] >= 99 && last[1] <= 5, "Not a full drain"); const span = (last[0] - d.samples[0][0]) / 60; need(Math.abs(span - d.runtimeMin - d.coolingMin) < 5, "Run time does not match the log");
  need(wh === 0 || (wh > 5 && wh < 45), "Impossible energy use");
  const by = {}; let loops = 0;
  for (const m of d.measures) {
    need(Array.isArray(m) && m.length === 3 && Number.isInteger(m[0]) && m[0] >= 1 && Object.hasOwn(M, m[1]) && fin(m[2], 1e-9, 1e12), "Malformed measurements");
    need(P.phases.includes(M[m[1]].phase), "Measurement from another profile"); need(ratio(m[1], m[2]) < 8, `Impossible result for ${m[1]}`); need(!(M[m[1]].max < m[2]), `Impossible result for ${m[1]}`);
    (by[m[1]] ??= []).push(m[2]); loops = Math.max(loops, m[0]);
  }
  for (const k in M) if (M[k].weight > 0 && P.phases.includes(M[k].phase)) need(by[k]?.length >= 3, `Missing measurements: ${k}`);
  need(Object.values(by).every(v => v.length <= loops) && loops * P.loopMin <= d.runtimeMin * 1.1 + 5, "More loops than time allows");
  const perf = geo(Object.entries(by).map(([k, v]) => [ratio(k, v.reduce((a, x) => a + x, 0) / v.length), M[k].weight])), stab = geo(Object.entries(by).filter(([, v]) => v.length >= 3).map(([k, v]) => [stability(v, M[k].lower), M[k].weight])), end = d.runtimeMin / P.runtime;
  const total = d.profile === "TORTURE" ? perf ** .45 * end ** .35 * (stab / P.stability) ** .2 : perf ** .25 * end ** .65 * (stab / P.stability) ** .1;
  return { score: Math.round(total * 1000), performance: Math.round(perf * 1000), endurance: Math.round(end * 1000), stability: stab };
}
