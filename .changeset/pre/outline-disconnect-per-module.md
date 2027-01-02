---
"hephaestus": patch
---

When you disconnect Outline, Hephaestus now deletes the answers that it wrote from the documents in a separate step, before the documents.
If the server then stops, or the deletion of the documents fails, the answers stay deleted. Hephaestus deletes the documents later.
