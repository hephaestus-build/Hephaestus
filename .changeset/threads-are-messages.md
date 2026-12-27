---
"hephaestus": minor
---

The outbox now records the state that Hephaestus requests for a thread on the work and the state that the tool confirms.

**Operators:** Stop every role for this upgrade. The migration moves the delivery records to `thread_message` and keeps the waiting actions. Update dashboards, alerts and SQL that use `RESOLVE_FEEDBACK_THREAD` to use `WORK_THREAD`.

**API clients:** The restore report now uses `WORK_THREAD` for requests to resolve or reopen a thread.
