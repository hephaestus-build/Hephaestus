---
"hephaestus": patch
---

The privacy journal now records when an instance admin replaces the login of a purged workspace, and an erasure recovery applies the replacement again. A recovery manifest can now contain the kind `NAMESPACE_ERASED`, as [Reapply erasures after a restore](https://docs.hephaestus.build/admin/erasure-recovery) says. The upgrade needs no action. [Back up and restore](https://docs.hephaestus.build/admin/backup-restore) now also says how to turn off again the login providers and AI connections that an admin deleted or turned off after the backup.
