---
"hephaestus": minor
---

When an Outline document is deleted in Outline, or you remove its collection, Hephaestus now stops only the answers that read the document. Before, it stopped every answer in progress in the workspace, and an answer stopped twice failed with "Hephaestus could not finish this reply". An answer that had read the document still stores nothing from it. Disconnecting Outline still stops every answer in progress in the workspace.

**Operators:** stop every server role before you start this release. A server of the previous release does not check whether a document was deleted while an answer read it.
