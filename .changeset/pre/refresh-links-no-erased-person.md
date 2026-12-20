---
"hephaestus": patch
---

A GitHub or GitLab refresh of an issue or pull request no longer links an erased person to it again. It assigns them to nothing, asks them for no review, and records them as no merger, review thread resolver or item event actor. The erasure sweep now also removes such links: a link that a refresh stored while the erasure started, and a link that an earlier release stored again after an erasure. On an instance with such earlier links, `HephaestusPersonDataReerased` can fire after the upgrade while the sweep removes them. This is expected.
