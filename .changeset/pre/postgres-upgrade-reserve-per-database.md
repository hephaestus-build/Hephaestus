---
"hephaestus": patch
---

The upgrade of the bundled PostgreSQL 18 to 19 now reserves 256 MiB of disk for each database that the installation added, not counting `postgres`, `template0` and `template1`. Before, it reserved 256 MiB in total, so a cluster with several such databases could take more space than the space check had counted. Nothing changes for a cluster with one such database. If you give the sizes to `hephaestus-postgres-upgrade-space.sh` yourself, `--sizes` now takes that count as a ninth number, at least 1.
