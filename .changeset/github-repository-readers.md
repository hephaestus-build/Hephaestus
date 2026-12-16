---
"hephaestus": minor
---

Hephaestus now records who can read a monitored private GitHub repository only after the daily sync lists every collaborator. If GitHub limits the request or returns an incomplete list, the repository waits for a complete sync. A removal event invalidates the affected listing.

The new `HephaestusRepositoryReadersWaiting` alert uses `monitored_repository_readers_waiting_seconds` to flag a wait of more than 26 hours. Internal GitHub repositories and GitLab projects still lack a complete list of readers.

**Operators:** Stop every role for a short off-peak upgrade. Run the migration before you start the new release.
