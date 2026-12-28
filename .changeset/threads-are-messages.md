---
"hephaestus": minor
---

The outbox now records the state that Hephaestus requests for a thread on the work and the state that the tool confirms.

**Operators:** Stop every role for this upgrade. The migration moves the delivery records to `thread_message` and keeps the waiting actions. Update dashboards, alerts and SQL that use `RESOLVE_FEEDBACK_THREAD` to use `WORK_THREAD`.

If your SQL reads `state`, `resolved`, `actor`, `generation`, `provider`, `reopens` or `resolve_written` from `feedback_thread_resolution`, join `thread_message` on `workspace_id` and `id`. Derive the state from `stop_reason`, `wanted` and `seen`. Use `coalesce(wanted, false)` for the old `resolved` value.

**API clients:** The restore report now uses `WORK_THREAD` for requests to resolve or reopen a thread.
