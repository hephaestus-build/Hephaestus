---
"hephaestus": patch
---

A workspace removal and a member's personal-data erasure no longer fail when they run at the same time. Before, they could block each other on the mentor's records of sealed reviews, and the database then ended one of them. Now the one that comes second waits until the other finishes. A Slack disconnect waits in the same way.
