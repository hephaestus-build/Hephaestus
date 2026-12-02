---
"hephaestus": minor
---

Operators can now give a person read-only database access to diagnose the review queue, without the application's password. The chart script `files/database-reader.sh` creates the login `hephaestus_reader`. It reads only the identifiers, states, stop reasons, attempt counts and times of reviews and their runs, and the provider type and limits of model connections. Three functions add the runner's per-practice timings, each review job's limits and each model connection's host. It reads no feedback, evidence, message text or credential, and no table with row-level security. It writes nothing in the Hephaestus database, opens at most 2 connections, and expires on the last day that you give, at most 30 days ahead. PostgreSQL logs each of its statements. Run the script again to set a new password and last day, or end the access with `ALTER ROLE hephaestus_reader NOLOGIN`. No Job runs it, and nothing changes until you run it.
