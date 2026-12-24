---
"hephaestus": patch
---

A failed daily maintenance of the authentication events no longer goes unnoticed. The server keeps these events in one partition for each month. If a month was created by hand in another time zone, PostgreSQL could not create the next one, and only its log showed that. New events were kept, but no expired month was deleted. The months now always start at midnight in Europe/Berlin, as the server already creates them. A run that fails counts in `privacy_job_completed_total` as the job `auth_event_retention`, and `HephaestusPrivacyJobFailing` fires after two failed days. The production operations runbook gives the repair.
