---
"hephaestus": patch
---

Removing the text of a team discussion message now takes the team redaction lock before it changes a message, in the same order as the removal of team guidance. A workspace deletion also takes the lock when the workspace has a team review. The erasure of a person's team discussion messages takes it before it changes them. The `team_redaction_lock_wait_seconds` metric has the new `taker` values `team_message_writer` and `team_message_erasure`. Nothing writes such a message yet, and the upgrade needs no action.
