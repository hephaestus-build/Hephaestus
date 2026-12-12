---
"hephaestus": minor
---

Operators can see where the mentor's review work waits or ends, and which producer took each sealed review. `agent_job_feedback_producer_total` counts each seal by `producer` and `reason`, and `mentor_review_waiting_seconds` gives the age of the oldest sealed review that the mentor did not open, and of the oldest queued review attempt that no runner claimed. `mentor_review_event_total` and `mentor_review_request_ended_total` count where the intake puts each sealed review and how each review request ends, including a request that expired with no decision. `HephaestusMentorReviewStalled` fires when review work waits more than 30 minutes. A review job now holds no producer until its seal chooses one: before, it read as `LEGACY`, which looked like a decision. The production operations runbook has a new step, [Find stalled or failed mentor review work](https://docs.hephaestus.build/admin/production-operations-runbook#find-stalled-or-failed-mentor-review-work).

**Operators:** This upgrade is a stopped upgrade. Stop every role, run the migration, then start all roles on the new release. A server of the previous release reads a job with no producer as a choice of another producer and skips its composition. See *Stop every role before a review job holds no producer until its seal chooses one* in the migration guide.
