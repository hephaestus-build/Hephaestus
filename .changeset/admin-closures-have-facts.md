---
"hephaestus": patch
---

The privacy journal now records when an instance admin deletes a login provider. An erasure recovery turns off that login provider again and ends the sessions of people who have no other way to sign in. A recovery manifest can now contain the kind `LOGIN_PROVIDER_DELETED`, as [Reapply erasures after a restore](https://docs.hephaestus.build/admin/erasure-recovery) says. [Back up and restore](https://docs.hephaestus.build/admin/backup-restore) now also says how to turn off again the AI connections and login providers that an admin turned off after the backup.
