---
"hephaestus": minor
---

Each GitHub connection has its own list of repositories in the API, at `/workspaces/{workspaceSlug}/connections/{connectionId}/repositories`. Workspace admins see the name and the state of each repository there. `historySince` says when the oldest issue or pull request was created that Hephaestus stores for the repository. It is absent until the older issues and pull requests are imported, and if the repository has none. With an access token they can include up to 20 repositories at once by full name. Hephaestus refuses a name that now names another repository than the one they chose. With the GitHub App the repositories are still chosen in GitHub. If several connections of a workspace read the same repository, each one shows it, and an admin can choose which connection reviews work and writes there.
