---
"hephaestus": patch
---

A practice result now keeps a record of who made the change that its review read. When an author, a committer or a co-author of that change later chooses **No AI**, the result closes to AI if it could read the change. When the account of that person is blocked, such a result also closes to people. If the person allows AI again, the result opens again. A practice status that people see can change because of this. The upgrade deletes nothing. It fills no earlier record, so a result stored before this release does not have the record. If such a result could read the change, it also closes when an earlier erasure removed the text of a stored commit of its pull request, so a practice status can change right after the upgrade. The erasure of a person can also remove such an older result of another developer, when the person is an author or a co-author of a stored commit of its pull request. The admin guide says which older results it does not find.
