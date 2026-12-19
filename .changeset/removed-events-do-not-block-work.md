---
"hephaestus": patch
---

Stored work from before an upgrade no longer blocks other work when the new release cannot read it. The server sets it aside, logs `event.publication.unreadable` and counts it in `event_publications_exhausted`. The operations runbook says what to do with it.
