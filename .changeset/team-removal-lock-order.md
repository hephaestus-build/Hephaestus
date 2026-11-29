---
"hephaestus": patch
---

Removing a team project or its work, or ending a membership, now takes submitted versions in a fixed order, so it cannot deadlock with a change that holds several of them. A claimed account now joins each moved team project at the time of the claim. A person erasure that finds a workspace held, for example by a workspace purge, now waits for a later pass instead of failing. Nothing writes these records yet, and the upgrade needs no action.
