---
"hephaestus": patch
---

One GitLab token now belongs to one connection.
Hephaestus rotates the token, and GitLab then ends the old one for everyone who uses it.
Hephaestus refuses a token that another connection already uses, and asks for a separate one.
Both workspaces show the problem until one of them has its own token.
Replace the token of one workspace before the shared token expires.
