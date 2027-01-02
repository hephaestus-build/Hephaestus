---
"hephaestus": patch
---

A person erasure now waits for the database transactions that were open when it started, and then finds the person's data again. So data that a provider sync was saving at that moment is erased and counted by the same request. Until the second search, the restricted-identity sweep leaves the person's memberships, item links and item text to the erasure, also while it is stopped. The wait normally takes less than a second. If a transaction is still open after 24 hours, the erasure stops with `OPEN_WRITES_NOT_ENDED`, and an administrator can resume it. The erasure now also stops before its next step if it finds a copy outside Hephaestus that the administrator did not confirm, such as feedback that was posted after the confirmation. Until that second search, **Resume erasure…** refuses such a copy once, and the next Resume can confirm it. A copy whose Slack answer another erasure deleted no longer blocks an erasure or its Resume.
