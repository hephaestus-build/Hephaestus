---
"hephaestus": patch
---

The metric `monitored_repository_readers_waiting_seconds` and its alert `HephaestusRepositoryReadersWaiting` leave out a repository that `hephaestus.sync.filters.*` keeps out of the synchronization. The alert now reports only a repository whose sync did not prove or renew who can see it.
