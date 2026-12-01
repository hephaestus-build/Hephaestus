---
"hephaestus": patch
---

A team discussion message can now rest on the team's current guidance. When that guidance loses its text, because the work behind it ended, or the guidance is deleted, the message loses its text too. Retiring or replacing guidance keeps earlier messages as they were. Deleting a practice now takes the team redaction lock before it deletes the practice's team guidance, and the `team_redaction_lock_wait_seconds` metric has the new `taker` value `practice_delete`. Nothing writes such a message yet, and the upgrade needs no action.
