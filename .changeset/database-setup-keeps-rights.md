---
"hephaestus": patch
---

The database role setup keeps the rights of the application role on each table and function that `hephaestus_owner` owns, and only a migration changes them. If you use an external PostgreSQL, run `files/database-roles.sh` from this release before its migration. Restore a logical archive with its owners and access rights, without `--no-owner` or `--no-acl`.
