---
"hephaestus": patch
---

Each workspace now has its own record of practice settings in the database. The first value in it is the time when the workspace got its copy of the practice catalog. Nothing changes on the pages.

**Operators:** Stop every role for the upgrade. The migration adds the table `practice_settings`, moves the time of the catalog copy into it for each workspace, and removes the column `practice_catalog_installed_at` of the table `workspace`. A server of the previous release cannot read a workspace after the migration.
