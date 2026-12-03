---
"hephaestus": minor
---

After an answer that loaded a repository or read one of its issues or pull requests, the next answer starts in a new sandbox. Nothing that the earlier answer read or ran stays for the next one. So the first reply after Hephaestus read code can take a few seconds longer. Hephaestus now also records which repositories each answer loaded or read, with the commit of each load. A conversation sandbox's Pod now has a grace period of 5 seconds when it is deleted.

**Operators:** stop every server role before you start this release. A server of the previous release could give the next answer the sandbox that already holds a repository.
