---
"hephaestus": patch
---

Automatic deployment no longer returns to the previous release across a release that stops every role. Before, a failed rollout could start the old servers and the old PostgreSQL image on a database that the new release had already changed. A host that follows releases now waits until you stop the servers, as for a major upgrade. A host that follows commits applies the change and tries again after a failure, but an interrupted upgrade [waits for you](https://docs.hephaestus.build/admin/pull-based-deployment#recover-a-host-that-follows-commits). The installed deployment tooling decides this, so a host on an earlier release needs the [newer tooling](https://docs.hephaestus.build/admin/pull-based-deployment#install-newer-reconciler-tooling) before its next stopped upgrade.
