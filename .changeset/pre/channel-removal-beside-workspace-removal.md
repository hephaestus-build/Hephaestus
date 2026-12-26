---
"hephaestus": patch
---

Removing a Slack channel while its workspace is being deleted no longer ends in a database deadlock. The request that comes second waits for a short time, and answers with a conflict if the first one takes longer. If the deletion finishes in that time, the removal answers that the channel was not found. If the database still stops the deletion to resolve a deadlock, Hephaestus repeats it by itself, up to three times.
