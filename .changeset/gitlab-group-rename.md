---
"hephaestus": patch
---

When a connected GitLab group gets a new path, the workspace now follows it. Hephaestus reads the group by its ID during each sync, and when an event names a project under another path. The teams of the group follow at the same time. Its webhooks stay as they are.
