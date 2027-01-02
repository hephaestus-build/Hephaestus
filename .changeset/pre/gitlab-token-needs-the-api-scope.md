---
"hephaestus": patch
---

Hephaestus no longer accepts a new GitLab token without the api scope. Before, a token that only reads replaced the stored one, and the first comment on GitLab failed. The page now asks for a token with the api scope.
