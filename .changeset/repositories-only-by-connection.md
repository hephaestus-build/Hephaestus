---
"hephaestus": minor
---

The API has one place for what a connection reads: `/workspaces/{workspaceSlug}/connections/{connectionId}/repositories` for GitHub and `/workspaces/{workspaceSlug}/connections/{connectionId}/projects` for GitLab. If Hephaestus cannot confirm that an admin can read a GitHub repository, the list shows only its name and GitHub ID. The older addresses under `/workspaces/{workspaceSlug}/repositories` are gone. Members find the repositories and projects that they can open under `/workspaces/{workspaceSlug}/work/github/repositories` and `/workspaces/{workspaceSlug}/work/gitlab/projects`.

**Operators:** Update each program of yours that calls an address under `/workspaces/{workspaceSlug}/repositories`. Do nothing if only the web app uses the API. The migration guide names the new address for each old one.
