---
"hephaestus": minor
---

One API request now replaces the token of a connection, for GitHub, GitLab and Outline: `PUT /workspaces/{workspaceSlug}/connections/{connectionId}/token`. The two earlier requests, one for the workspace and one for Outline, are gone.

A new Outline API key now shows in the configuration audit of the workspace, as a GitHub or GitLab token does.

**Operators:** If your own program replaces a token through the API, update it before the upgrade. The web app needs no change.
