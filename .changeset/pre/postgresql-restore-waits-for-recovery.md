---
"hephaestus": patch
---

A point-in-time restore of the bundled PostgreSQL keeps its target. Before, the first start after a restore could stop in the last step of the recovery, and then replay the writes after the target.
