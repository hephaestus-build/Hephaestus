---
"hephaestus": minor
---

**Operators:** Before the upgrade, resume or disconnect each suspended connection. If one exists, the upgrade stops before it changes the database, because only a person can decide this.

A connection to GitHub, GitLab, Slack or Outline is now pending, active or disconnected. The API no longer accepts `SUSPENDED` as the state of a connection, and the sync status of a removed connection reads "Disconnected" instead of "Suspended". To pause all work of a workspace, suspend the workspace. The history of earlier suspensions stays. The personal Slack settings no longer show a workspace as paused.
