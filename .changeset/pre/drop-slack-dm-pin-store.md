---
"hephaestus": minor
---

Hephaestus no longer keeps the empty Slack direct-message pin table. Nothing ever wrote to it, so no data is removed.

**Operators:** This upgrade is a stopped upgrade. Stop every server, run the migration, then start all servers on the new release. A server of the previous release reads a connection column that the migration drops. See *Stop every role before the Slack pin store is dropped* in the migration guide.
