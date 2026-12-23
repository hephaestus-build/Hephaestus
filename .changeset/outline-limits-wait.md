---
"hephaestus": patch
---

When Outline limits its calls, Hephaestus waits until the time that Outline names and then continues.
A sync waits up to one minute for a limit, at most twice for each read, and then continues. A longer limit ends the run.
A change that Outline sends stays in the inbox until the limit ends, if that is less than 6 hours away. The wait does not use up its attempts.
An event for a document that names no document ID is different. It starts a sync of the whole workspace.
If a limit ends that sync, the event does not wait, and the next scheduled sync reads the change.
A late answer to an earlier call does not hide that Outline refused the key since then.
The metric `outline.api.ratelimit.throttles` is now a counter and counts the refusals by `route`. Prometheus shows it as `outline_api_ratelimit_throttles_total`.
The metrics `outline.api.ratelimit.limit`, `outline.api.ratelimit.remaining` and `outline.api.ratelimit.seconds_until_reset` no longer exist, because Outline sends these numbers only when it refuses a call.
