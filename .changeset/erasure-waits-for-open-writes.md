---
"hephaestus": patch
---

A person erasure now waits for the database writes that were open when it started, and then finds the person's data again. So data that a provider sync was saving at that moment is erased and counted by the same request. The wait normally takes less than a second. If a write is still open after 24 hours, the erasure stops with `OPEN_WRITES_NOT_ENDED`, and an administrator can resume it. The erasure now also stops before its next step if it finds a copy outside Hephaestus that the administrator did not confirm, such as feedback that was posted after the confirmation. An erasure that started before the upgrade can ask once more about a copy that was already confirmed. The upgrade adds three columns to the erasure requests. During a rolling upgrade, a server of the previous release cannot read an erasure that waits for open writes: its person data requests page and its erasure passes can fail until that server stops.
