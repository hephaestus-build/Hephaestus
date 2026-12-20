---
"hephaestus": patch
---

Activity now shows a repository only when it is public on GitHub or GitLab, or when Hephaestus can confirm that every workspace member may read it. For a private repository, a recent, complete list of its members must give every member, through their linked account, a role that can read code. On GitLab, that is Reporter or higher, and access through an invited group does not count. When Hephaestus cannot confirm one member, the repository does not appear in the Activity counts, positions, timeline or repository filter for anyone. It appears again when a recent, complete list confirms every member.

Open work, such as a review request, appears only to a person who may read its repository. It appears when the repository is public, or when a recent, complete list gives that person a role that can read code. Another member who cannot read the repository does not hide it. After the update, and after a change to anyone's access to a private repository, Hephaestus needs the next complete list. Until then, the repository and its open work can be missing for everyone.

No operator action is needed. During a rolling upgrade, a server running the earlier release can still change a repository's collaborator list. Activity can use that changed list to decide whether to show the repository. Once all earlier servers have stopped, the next complete collaborator sync replaces the list. To avoid this overlap, use a [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades).
