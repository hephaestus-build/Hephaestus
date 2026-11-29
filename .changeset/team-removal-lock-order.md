---
"hephaestus": patch
---

Removing a team project or its work, or ending a membership, now takes submitted versions in a fixed order, so it cannot deadlock with a change that holds several of them. Nothing writes these records yet, and the upgrade needs no action.
