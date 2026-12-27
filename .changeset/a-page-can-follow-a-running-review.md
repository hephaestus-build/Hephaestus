---
"hephaestus": minor
---

Hephaestus can now tell an open page at once when a running review changes: when a practice starts or ends, and when the review waits, stops or ends. The reads of a review have a new part for this, and each has a stream beside it. A person sees the progress of the practices that review their own work before the first result is there. No screen uses this yet.

Each server opens one more connection to PostgreSQL, so the chart plans one more for each server. With the `dev.yaml` profile, `max_connections` rises from 120 to 140 and the memory of the database from 4020 MiB to 4601 MiB. If you set `postgresql.parameters.max_connections` yourself or use an external database, check that it holds one more connection for each server, and for each server that still stops during an upgrade.

The upgrade stops all changes to reviews for a short time while it adds one row for each review. It waits at most 5 seconds for each of three tables, so about 15 seconds in total. If it cannot lock a table in that time, this step stops and changes nothing. Earlier steps of the same upgrade stay.

The new metrics start with `practice_review_stream`, and the new alert `HephaestusReviewStreamsFailing` shows when open pages no longer hear about changes at once.
