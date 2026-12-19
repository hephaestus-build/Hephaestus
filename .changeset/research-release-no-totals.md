---
"hephaestus": minor
---

A research dataset no longer carries totals for the whole dataset, and the export page shows the configured minimum of participants, such as "20 or more", instead of exact counts. A total can describe fewer than five people, and the totals of two exports with overlapping days could be subtracted. The file is now schema version 2 and has no `counts` field. Each review still lists its own counts. The new `minimumParticipants` field states the configured minimum. The research team counts the listed participants and rows itself. The audit entry of an export names the minimum that it met, not its counts.
