---
"hephaestus": patch
---

A person-data erasure step for team guidance or team messages now waits at most the database's lock timeout for the team redaction lock. Then it leaves the step for a later pass, and the `HephaestusPersonErasureDeferred` alert fires if it keeps waiting for an hour. No wait for the lock can now pass a minute, so the `HephaestusTeamRedactionLockSlow` alert is removed. The `team_redaction_lock_wait_seconds` metric now also counts a wait that gave up.
