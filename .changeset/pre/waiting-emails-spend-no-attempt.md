---
"hephaestus": patch
---

The correction of commit links no longer gives up on an email while no connection can ask about it. A refused token, a rate limit, a paused installation or a missing connection spends no attempt, and the other connections continue. An outage can spend attempts, but never the last one. The email waits and is asked again when the connection works. The new gauge `commit_identity_waiting_for_connection` counts these emails, and `commit_identity_pending` now counts only the emails that a connection can ask about.
