---
"hephaestus": minor
---

Each GitLab connection has its own list of projects in the API, at `/workspaces/{workspaceSlug}/connections/{connectionId}/projects`. Workspace admins see the path and the state of each project there, and can include up to 20 projects at once. Hephaestus refuses a path that now names another project than the one they chose. An admin can pause a project, which keeps its work, and resume it later. A paused project can be ended, and then Hephaestus removes its work. If several connections of a workspace read the same project, each one shows it, and an admin can choose which connection reviews work and writes there.
