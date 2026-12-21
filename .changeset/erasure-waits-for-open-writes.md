---
"hephaestus": patch
---

A person erasure now waits for the database writes that were open when it started, and then finds the person's data again. So data that a provider sync was saving at that moment is erased and counted by the same request. The wait normally takes less than a second. If a write is still open after 24 hours, the erasure stops with `OPEN_WRITES_NOT_ENDED` before it erases anything, and an administrator can resume it. A new copy outside Hephaestus that appeared after the confirmation now stops the erasure before its first step. The upgrade adds two columns to the erasure requests.
