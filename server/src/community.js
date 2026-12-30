// Opt-in summary fields only. Never return journals, attestation data, or the full payload.
const fields = `run,model,model_attested AS attested,storage_gb AS storage,android,build,day,score,performance,
 endurance,stability,runtime_min AS minutes,json_extract(payload,'$.soc') AS chip,
 json_extract(payload,'$.ramMb') AS ram,
 json_extract(payload,'$.pilot') AS pilot, json_extract(payload,'$.region') AS region,
 json_extract(payload,'$.maker') AS maker, json_extract(payload,'$.meanW') AS meanW`;
const visible = "json_type(payload,'$.publicSummary') = 'true'";
export async function community(db, profile, version, id = null) {
  const query = `WITH public AS (SELECT ${fields} FROM results WHERE profile=? AND score_version=? AND ${visible}),
    ranked AS (SELECT *,COUNT(*) OVER () AS population,
      ROUND(100.0*CUME_DIST() OVER (ORDER BY score)) AS percentile FROM public)
    SELECT * FROM ranked ${id ? 'WHERE run=?' : ''} ORDER BY score DESC,run LIMIT 500`;
  return (await db.prepare(query).bind(profile, version, ...(id ? [id] : [])).all()).results;
}
export function resultPage(row) {
  const esc = x => String(x).replace(/[&<>"']/g, c => "&#" + c.charCodeAt(0) + ";");
  return `<!doctype html><html lang="en"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
  <title>Flatline · ${esc(row.model)}</title><style>body{margin:8vh auto;padding:0 6vw;max-width:44rem;background:#090a1b;color:#f7f5ff;font:18px/1.5 system-ui}
  strong{font:bold 5rem monospace;color:#58f6ec}h1{color:#ff639f}a{color:#bc99ff}</style>
  <main><p>FLATLINE / ${esc(row.profile)} / ${esc(row.day)}</p><h1>${esc(row.model)} · ${esc(row.storage)} GB</h1>
  <strong>${esc(row.score)}</strong><p>${row.attested ? 'Verified model' : 'Model unverified'} · Android ${esc(row.android)}</p>
  <p>Performance ${esc(row.performance)} · Endurance ${esc(row.endurance)} · ${Math.round(row.minutes)} min</p>
  <p>${esc(row.percentile)}% of ${esc(row.population)} shared results scored at or below this score.</p>
  <a href="/?profile=${esc(row.profile)}">View leaderboard</a></main></html>`;
}
