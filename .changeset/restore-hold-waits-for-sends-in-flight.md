---
"hephaestus": patch
---

After a database restore, a send that is still running records its own result, and the outgoing hold waits for it. A confirmed send counts as found. Any other end is listed as unproven in the restore report. Before, such a send could not record its result, and only a later check of the provider settled it.
