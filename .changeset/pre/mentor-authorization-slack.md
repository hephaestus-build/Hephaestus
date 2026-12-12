---
"hephaestus": patch
---

The upgrade records the authority of each Slack connection apart from the connection: a reconnect, a new credential or a disconnect raises its generation, and unlinking an identity or leaving a workspace raises the person's own. Only the mentor, which is not on yet, reads them, so nothing changes for people. Operators get `mentor_authority_busy_total` and the alert `HephaestusMentorAuthorityBusy`, which fires when a long write keeps holding a row that the mentor checks.
