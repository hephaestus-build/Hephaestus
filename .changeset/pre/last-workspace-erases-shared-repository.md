---
"hephaestus": patch
---

Hephaestus now deletes its copy of a repository, with the issues, pull requests and commits, in two more cases:

- The last workspaces that use the repository stop using it at the same time.
- The GitLab project moves out of the connected group of the last workspace that monitors it, or GitLab no longer reports it.

Before, the copy could stay in the database although no workspace used it.
