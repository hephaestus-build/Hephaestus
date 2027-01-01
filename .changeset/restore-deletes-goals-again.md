---
"hephaestus": patch
---

After a restore from a backup, the recovery now deletes again each goal, preference and note that a person deleted after that backup. Before, the recovery of an instance with such a deletion stopped with "Erasure recovery is incomplete (ERASURE_INCOMPLETE)", and the instance could not start.
