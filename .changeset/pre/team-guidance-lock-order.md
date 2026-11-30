---
"hephaestus": patch
---

Removing a project team's guidance text now takes the team redaction lock, in one order. A version end, a deleted observation, a person-data erasure and a workspace purge first lock the versions and results they need, then take the lock, then change the guidance. A workspace deletion that meets a held lock fails with a conflict and can be retried. By then it has disconnected the workspace's integrations and erased their synced data; the rest of the workspace stays. A person-data erasure waits for the lock. The new `team_redaction_lock_wait_seconds` metric times their waits, and the `HephaestusTeamRedactionLockSlow` alert fires when one waits more than a minute. Nothing writes team guidance yet, and the upgrade needs no action.
