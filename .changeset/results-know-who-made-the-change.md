---
"hephaestus": patch
---

A Check now keeps a record of who made the change that its review read. When an author, a committer or a co-author of that change later chooses **No AI**, the Check closes to AI if it could read the change. When the account of that person is blocked, such a Check also closes to people. If the person allows AI again, the Check opens again. A practice status that people see can change because of this. It fills no earlier record, so a Check stored before this release does not have the record. If such a Check could read the change, it also closes when an erasure from this release on removes the text of a stored commit of its pull request. The erasure of a person can also remove such an older Check of another developer, when the person is an author or a co-author of a stored commit of its pull request. The admin guide says which older Checks it does not find.
