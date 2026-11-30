---
"hephaestus": patch
---

Hephaestus handles repeated stop refusals while closing context commands and review measurements. A review measurement that exits during shutdown can still upload its result. The sandbox waits for the active measurement to exit before reusing its workspace.
