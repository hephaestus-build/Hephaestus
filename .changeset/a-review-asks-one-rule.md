---
"hephaestus": patch
---

A review that starts at the moment when an admin pauses its workspace goes back to the queue and spends no retry. Before, that review ended.

A queued review whose every practice is about a person whom an admin hid now ends before it starts, so it uses no model.

Each model call of a review now asks once more whether the call may go, immediately before it leaves. If a change is in progress at that moment, the call waits and asks again.

If a person chooses No AI after their review has results, the review now records why it gives no feedback. Before, that review failed. A review that a project team reads no longer fails either when the workspace turns off AI for team work. It records that no feedback was written.

**Operators:** the metric `agent_review_permission_seconds` and the alert `HephaestusReviewAnswersBusy` show when reviews wait a long time for such a change. No action is necessary.
