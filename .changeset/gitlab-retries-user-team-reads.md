---
"hephaestus": patch
---

When GitLab answers with a server error or a timeout, the event now waits for GitLab to recover.
For every provider, an event that keeps failing because the provider or the database is unavailable now becomes a dead letter 6 hours after its first such failure, instead of retrying forever.
The `HephaestusInboxDeadLetter` alert fires. After the provider recovers, replay the event from the dead-letter list.
