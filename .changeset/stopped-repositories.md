---
"hephaestus": patch
---

Hephaestus now stores the stopped GitLab projects with the workspace, not in the settings of its GitLab connection. Nothing changes in the app. Each stopped project stays stopped, and the workspace keeps its work.

**Operators:** Stop every role for the upgrade. Run the migration before starting the new release. A server of the previous release does not know the new place of the stopped projects.
