CREATE TABLE nonces (nonce TEXT PRIMARY KEY, expires INTEGER NOT NULL);
CREATE TABLE results (
  run TEXT PRIMARY KEY, profile TEXT NOT NULL, score_version INTEGER NOT NULL, model TEXT NOT NULL, model_attested INTEGER NOT NULL, storage_gb INTEGER NOT NULL,
  android TEXT NOT NULL, build TEXT NOT NULL, app TEXT NOT NULL, day TEXT NOT NULL,
  score INTEGER NOT NULL, performance INTEGER NOT NULL, endurance INTEGER NOT NULL, stability REAL NOT NULL, runtime_min REAL NOT NULL,
  payload TEXT NOT NULL
);
CREATE INDEX results_rank ON results (profile, score_version, model, storage_gb, score);
-- Counts submissions per attestation issuer and day, to stop one phone flooding the board. Deleted after two days.
CREATE TABLE quota (issuer TEXT NOT NULL, day TEXT NOT NULL, n INTEGER NOT NULL, PRIMARY KEY (issuer, day));
