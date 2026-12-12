---
"hephaestus": patch
---

After a database failover, each server picks up queued reviews and turns at once, instead of at its next poll. The admin guide states the supported database topology, one primary with a synchronous standby, and what a failover keeps.
