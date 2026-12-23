---
"hephaestus": patch
---

Hephaestus reads the role of an admin in the same step that makes the change.
This applies when the admin connects or disconnects a tool, replaces its token, or adopts a GitHub App installation.
It also applies to a new workspace, if only instance admins can create one.
Without the role, nothing changes.
