---
"hephaestus": patch
---

A report from **Send feedback** no longer becomes two GitHub issues when GitHub does not confirm the first one. Hephaestus then only looks for the issue. If it does not find it, the report waits in **Needs action**, and **Retry** looks once more before it files again.

The same holds for `/publish`: a new `/publish` looks once more before it creates the public issue again. **Make private** first looks for the moved issue, and sends the move again when it is not there.

A `/publish` that GitHub refuses now stops after one attempt, and a maintainer can comment `/publish` again. If GitHub accepts the public issue but refuses the comment or the close on the private one, the report still shows its public issue.
