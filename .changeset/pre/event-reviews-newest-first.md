---
"hephaestus": patch
---

When practice reviews queue up, Hephaestus now reviews the newest change to the work first. A review that a person asks for still goes first. Before, the oldest queued review ran first, so a busy queue reviewed work that had already changed, and feedback came too late to help.

Requested reviews that were already queued at the upgrade keep their old place and run among the event reviews. `HephaestusInteractiveRunWaiting` now watches conversation turns only, because requested reviews share the interactive band and their model pool paces them. `HephaestusAgentQueueStalled` still covers them.
