---
"hephaestus": patch
---

Erasing a person also removes their email from commits that were not linked to them. When GitHub or GitLab names the erased account beside a commit email, Hephaestus removes the email from the author, the committer and the contributors of every commit of that provider. It also removes the message and the file list of each commit where the email is that of the author or of a stored co-author. An email in any other message stays.
