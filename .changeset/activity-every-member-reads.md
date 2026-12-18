---
"hephaestus": patch
---

Activity now shows a repository only when it is public on GitHub or GitLab, or when Hephaestus can confirm that every workspace member may read it. For a private repository, a recent, complete list of its members must give every member, through their linked account, a role that can read code. On GitLab, that is Reporter or higher, and access through an invited group does not count. When Hephaestus cannot confirm one member, the repository does not appear in Activity, its counts, its repository filter or open work for anyone. It appears again when a recent, complete list confirms every member. After the update, each private repository waits for its next complete list.

No operator action is needed. During a rolling upgrade, a server running the earlier release can still change a repository's collaborator list. Activity can use that changed list to decide whether to show the repository. Once all earlier servers have stopped, the next complete collaborator sync replaces the list. To avoid this overlap, use a [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades).
