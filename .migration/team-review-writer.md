#### 🔴 Stop every role before the review writer changes

- **When:** before the window, in the window
- **Action:** Restore the default review writer and let it finish pending work. Remove the names below from your own dashboards, alert rules and alert routes. Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades).

If you set a different writer under `hephaestus.practice-review.feedback-producer`, remove those settings on the previous release.
Keep `hephaestus.mentor.review.enabled=true` until the earlier work finishes.
Take a new recovery point, stop every role and run the migration.

The migration stops if a review, job, event, request, attempt or open record still needs the earlier writer.
If it reports **Unfinished feedback**, restore the previous release and its database from the recovery point.
If a suspended workspace has pending work, ask its admin to [resume the workspace](https://docs.hephaestus.build/user/workspace#resume-a-suspended-workspace).
Let the previous release finish the work. Then take a new recovery point and try again.

The upgrade removes the input copies that the earlier writer used.
The previous release cannot run on the new schema.
The upgrade keeps completed reviews and feedback that is ready to send.
Start all roles on the new release.

The release removes these alerts, metrics and log records of the earlier writer.
Remove them from your own dashboards, alert rules, alert routes and log searches.
An alert rule that reads a removed metric finds no data.

| Kind | Removed name |
| --- | --- |
| Alert | `HephaestusMentorReviewStalled` |
| Alert | `HephaestusMentorReviewWaitingReadFailing` |
| Alert | `HephaestusWorkPlaceHandoffFailing` |
| Metric | `mentor_review_waiting_seconds` |
| Metric | `mentor_review_waiting_read_failed_total` |
| Metric | `mentor_review_request_ended_total` |
| Metric | `mentor_review_outcome_total` |
| Metric | `mentor_review_check_refused_total` |
| Metric | `agent_job_work_place_handoff_total` |
| Log record | `mentoring.review.request.ended` |
| Log record | `mentoring.review.waiting.read.failed` |
| Log record | `mentor.review.check_refused` |

These metrics stay, but new reviews no longer count under some label values.
Remove a selector that names only these values:

| Metric | Label | Values without new counts |
| --- | --- | --- |
| `mentor_review_pass_failures_total` | `step` | `timeouts` |
| `mentor_review_call_refused_total` | `refusal` | `consent_changed` |
| `mentoring_events_total` | `kind` | `REVIEW_REQUEST_ENDED`, `REVIEW_WAITING_READ_FAILED` |
| `mentor_review_event_total` | `reason` | `owner_refused`, `author_not_consenting`, `author_not_member` |
| `agent_job_feedback_producer_total` | `producer` | `mentor`, `work_place` |
| `agent_job_feedback_producer_total` | `reason` | `not_selected`, `owner_bound`, `unsupported_route`, `no_linked_author`, `several_authors`, `author_inactive`, `author_not_member`, `author_not_consenting`, `owner_refused` |

The log records `review.producer.chosen` and `mentoring.review.event.taken` carry the same producer and reason values.
