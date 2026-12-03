---
"hephaestus": patch
---

After a database restore, erasure recovery now sets each workspace's course end again, as the live installation had it. Each course end change is now a privacy journal fact. Recovery ends team work no later than every recorded keep-until, and restores the last course end before the server serves requests. List these changes in the recovery manifest as `TEAM_COURSE_END_CHANGED` facts, with their recording time (see the erasure recovery guide). The `privacy.journal.recorded` event now carries `privacy.journal.recorded.at`, so a recovery without the journal bucket can order the facts. Setting or clearing the course end can now answer 503 while its recovery record is stored.

**Operators:** Stop every role for this upgrade. A server of the previous release records no fact when it changes a course end, so a restore could not set that change again. It also cannot read the new fact in the journal.
