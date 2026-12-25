---
"hephaestus": patch
---

If an erased person was both the author and the committer of a commit, a later sync no longer stores their email again in the role that had no link to them. An author or committer who is linked to another person stays until GitHub or GitLab names the erased person beside that email. Hephaestus also no longer asks GitHub again on each sync and each push about commits whose author an erasure removed.
