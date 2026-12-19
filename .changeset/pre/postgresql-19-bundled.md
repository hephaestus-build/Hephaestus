---
"hephaestus": minor
---

A new installation's bundled PostgreSQL runs PostgreSQL 19. An existing bundled PostgreSQL 18 keeps running on 18 until you upgrade it in a stopped window. The upgrade can link the data files in place when the disk has no room for a copy, and each way back to 18 is documented. The bundled PostgreSQL now checks at every start that its indexes match the C library of the image, so each start takes a little longer.

**Operators:** Upgrade the bundled PostgreSQL to 19 in the stopped window of this release, or before Hephaestus 1.0.0: [Upgrade the bundled PostgreSQL to 19](https://docs.hephaestus.build/admin/upgrade#upgrade-the-bundled-postgresql-to-19). With `postgresql.backup.enabled`, set `postgresql.majorVersion` in the first apply of this release, to the PostgreSQL version that then runs, or the chart refuses to render.
