---
"hephaestus": patch
---

The alert **HephaestusDatabaseDeadRowsHigh** no longer fires for a healthy table after PostgreSQL lost its counters, for example in a crash of the host. Before, it compared the dead rows with the few rows written since then, and could keep firing while no cleanup was due.
