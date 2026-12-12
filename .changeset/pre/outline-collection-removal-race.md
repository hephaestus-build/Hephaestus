---
"hephaestus": patch
---

When you remove an Outline collection while a sync runs, no document of that collection stays behind. Before, a document that the sync wrote during the removal stayed, and the next sync never removed it.
