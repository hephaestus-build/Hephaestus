---
"hephaestus": patch
---

A repository or project stays available when GitHub or GitLab refuses every request of the connection.
That happens when a token is no longer valid, when the owner of the GitLab token is deactivated, or when the GitHub App installation is suspended.
The sync reports a failure, and the next sync that GitHub or GitLab answers reads the repositories again.
A repository that the provider does not let a good token read shows as unavailable.
When you enter a GitHub token that may not read the organization, the message says so and names what to check.
When GitHub limits the GitHub App, Hephaestus waits.
