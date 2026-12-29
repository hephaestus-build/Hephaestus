---
"hephaestus": minor
---

The database table `instance_settings` has the name `public_usage_policy`, because it only stores the switch and the withdrawals of **Hephaestus in numbers**. The unused table `release_start` is gone.

**Operators:** Stop every role and verify the backup before the migration. Start all roles on the new release. If a script reads the withdrawals from the database, read the table `public_usage_policy`.
