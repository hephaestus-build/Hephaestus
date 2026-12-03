---
"hephaestus": patch
---

A resumed person erasure now keeps the erased count of each store that finished before it stopped, and counts only the new rows on top. An erasure that started before an upgrade added a store with a fixed selection now stops with `SELECTION_INCOMPLETE`, which Resume repairs, instead of `STORE_ERASURE_FAILED`. The server log names that store.
