---
"hephaestus": patch
---

Resuming a stopped person erasure now finds the person's data again. Data that matched the person after you confirmed the erasure, such as an Outline document from a later sync or feedback written in the meantime, is erased too. A new copy outside Hephaestus is listed for removal first, as at the first confirmation. A request that stopped because its saved selection missed data shows the code `SELECTION_INCOMPLETE`, and Resume finishes it. This also repairs a request that stopped with "Erasure contributor inventory changed" after an upgrade.
