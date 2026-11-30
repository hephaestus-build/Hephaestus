---
"hephaestus": patch
---

Removing a team project or its work, or ending a membership, now takes submitted versions in a fixed order, so it cannot deadlock with a change that holds several of them. A claimed account now joins each moved team project at the time of the claim. A person erasure now leaves a held workspace row for a later pass. An erasure that meets other rows of a running workspace purge can still stop, as before. Nothing writes these records yet, and the upgrade needs no action.
