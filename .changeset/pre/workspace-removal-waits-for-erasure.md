---
"hephaestus": patch
---

A workspace removal and a member's personal-data erasure that run at the same time no longer end one of them with a database deadlock on the mentor's records. Now the one that comes second waits for the other. A Slack disconnect waits in the same way. A wait that outlasts the database's lock limit still stops the waiting step, and an erasure then continues in a later pass.
