---
"hephaestus": patch
---

Hephaestus reads the server address and the token of a GitHub or GitLab connection together when it fetches a repository. When it cannot get a token for an active GitHub connection, it stores the commits that a push to the default branch lists.
