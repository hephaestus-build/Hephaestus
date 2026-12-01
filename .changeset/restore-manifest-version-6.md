---
"hephaestus": minor
---

An erasure recovery after a database restore now reads manifest version 6: a header and a list of privacy facts, each with its kind, its entry ID from its `privacy.journal.recorded` log event, and its references. Recovery skips a fact that the restored journal already holds or that the backup already covers, and records each fact that it reapplied, so a later restore does not reapply it again.

**Operators:** rewrite a retained erasure recovery manifest in version 6 before you use it with this release. Startup refuses version 5 and earlier. See [Reapply erasures after a restore](https://docs.hephaestus.build/admin/erasure-recovery#write-the-manifest).
