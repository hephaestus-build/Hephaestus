---
"hephaestus": patch
---

A synchronization now stores an answer about a repository, a member, a team or a permission only while its connection and token stay the same.
If the workspace disconnects or replaces the token while Hephaestus reads GitHub or GitLab, Hephaestus does not store the answer.
After a disconnect, the synchronization stops. After a new token, a GitHub synchronization repeats the step that ran, with the new token.
The import of older GitHub history waits for its next run instead.

A GitLab synchronization goes on with the new token. What it read at the moment of the change can wait for the next synchronization.
A repair of the history can then end with a warning. Start it again.

If a workspace leaves a repository that another workspace also uses, Hephaestus no longer indexes the repository again for the workspace that left.
If a project moves and another workspace already uses the new path, a workspace that leaves the project no longer erases it for both.
If a workspace leaves a repository while Hephaestus repairs its activity, Hephaestus no longer adds activity of that repository to the workspace.
If Hephaestus erases the data of a GitHub or GitLab connection that ended, it also erases the monitored repositories that it did not index yet.

If the token of a GitLab connection is replaced while Hephaestus reads GitLab for an event, Hephaestus handles the event again with the new token.
