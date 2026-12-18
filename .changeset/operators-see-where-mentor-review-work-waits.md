---
"hephaestus": minor
---

Operators can see which producer took each sealed review in `agent_job_feedback_producer_total`. For reviews by a person's own mentor, `mentor_review_waiting_seconds` shows how long the oldest review has waited at each stage. `HephaestusMentorReviewStalled` warns when that wait exceeds 30 minutes. `mentor_review_request_ended_total` counts how those requests end, including requests that expire without a decision. The intake counter `mentor_review_event_total` also counts team reviews. These waiting and intake metrics and the request counter exclude work place reviews.

A review job now holds no producer until its seal chooses one: before, it read as `LEGACY`, which looked like a decision. The production operations runbook has a new step, [Find stalled or failed mentor review work](https://docs.hephaestus.build/admin/production-operations-runbook#find-stalled-or-failed-mentor-review-work).

**Operators:** This upgrade is a stopped upgrade. Stop every role, run the migration, then start all roles on the new release. A server of the previous release reads a job with no producer as a choice of another producer and skips its composition. See *Stop every role before a review job holds no producer until its seal chooses one* in the migration guide.
