---
"hephaestus": patch
---

An Outline sync now tries a collection again at its end if a document could not be stored, because the document, the workspace or its connection changed at that moment. Before, the document waited for a later sync.
