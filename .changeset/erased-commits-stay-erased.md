---
"hephaestus": patch
---

The commits of a person who is erased from this release on stay erased. A later sync, push or local Git capture no longer writes the removed message, file list, author or committer again while Hephaestus keeps the commit. If the person was a co-author, the message and the file list of the whole commit go, also for its other authors. If a repository is removed and added again, its commits come back without this protection. If GitHub names an erased person when Hephaestus asks for the details of a commit, Hephaestus also removes that person's part of it. On a commit whose message was erased, Hephaestus no longer stores a co-author without a linked profile, because that can be the erased person.
