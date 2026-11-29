---
"hephaestus": patch
---

Removing a project team's guidance text now takes the one team redaction lock, so a version end, a deleted observation, a person-data erasure and a workspace purge no longer risk a deadlock when they meet. A workspace purge locks the workspace's submitted team versions first. A purge and a person-data erasure wait for the lock however long its holder runs. The new `team_redaction_lock_wait_seconds` metric times their waits, and the `HephaestusTeamRedactionLockSlow` alert fires when one waits more than a minute. The upgrade needs no action.
