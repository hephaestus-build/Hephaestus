---
"hephaestus": patch
---

A repository that an admin adds by hand now also gets its first sync if another sync of the workspace runs. It waits until that one ends. If Hephaestus still has a copy of a deleted or renamed repository under the same name, the added one takes the name. A workspace that still uses the old one removes it first.
