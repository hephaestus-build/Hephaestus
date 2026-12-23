---
"hephaestus": patch
---

Product feedback now waits when GitHub limits the GitHub App, also when another part of Hephaestus met the limit.
Hephaestus tries again when a read of an issue or a repository fails because GitHub is not available for a moment.
If a maintainer moved the issue of an erased report to another repository, Hephaestus now removes the text there, if the App can reach that repository.
