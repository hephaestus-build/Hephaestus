---
"hephaestus": patch
---

The privacy journal now records when an instance admin replaces the login of a purged workspace or deletes a login provider. An erasure recovery applies both again: it turns off a deleted login provider and ends the sessions of people who have no other way to sign in. A recovery manifest can now contain the kinds `NAMESPACE_ERASED` and `LOGIN_PROVIDER_DELETED`, as [Reapply erasures after a restore](https://docs.hephaestus.build/admin/erasure-recovery) says. The upgrade needs no action. [Back up and restore](https://docs.hephaestus.build/admin/backup-restore) now also says how to turn off again the AI connections and login providers that an admin turned off after the backup.
