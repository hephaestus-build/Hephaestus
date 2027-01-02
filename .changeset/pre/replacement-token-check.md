---
"hephaestus": patch
---

Hephaestus now checks a new GitHub or GitLab token before it replaces the stored one. If the provider refuses the token, or the token does not reach the group or the repositories of the workspace, the old token stays and the page says why. The token form now also says to use a token of the same account, because Hephaestus may be unable to change or remove comments that another account posted.
