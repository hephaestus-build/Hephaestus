---
"hephaestus": patch
---

Hephaestus now waits for GitHub's limits also when it reads members, repository names and the repositories of the GitHub App, and all workspaces with the same access to GitHub share the wait.
If GitHub ends the access token of the App early, Hephaestus gets a new one and goes on.
If GitHub refuses a personal access token in one of these reads, the connection now shows it.
