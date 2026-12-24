---
"hephaestus": minor
---

A disconnect from GitLab or the deletion of a workspace now also revokes the access token in GitLab, if it is a group or project access token that no other workspace uses. Everything else that uses this token then loses access, and the dialog says so before you confirm. If GitLab does not confirm it, **Provider resource cleanup** says so and names the place in GitLab where you revoke the token.
