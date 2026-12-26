---
"hephaestus": minor
---

In **Review settings**, an admin can pause or resume **Send feedback** while another admin changes what Hephaestus reviews. Both changes are now saved.

The switch **Post feedback after merge** is gone. Hephaestus posts no new feedback on work that is merged or closed. This also applies to a workspace where the switch was on, and to feedback that still waits for such work at the upgrade. The developer still gets feedback on the Practice profile and in conversation.

**AI clients:** The new tool `get_feedback_settings` returns whether feedback is sent or paused. `get_review_settings` no longer returns it. `set_feedback_delivery` needs the `etag` of `get_feedback_settings`.

**API clients:** `deliveryStatus` moves from `/practices/review-settings` to `/feedback-settings`. `deliverToMerged` is gone. The old address ignores both fields without an error, so a program that still sends `PAUSED` there does not pause feedback.

**Operators:** Stop every role for the upgrade. The migration moves the pause of each workspace into the table `feedback_settings` and removes the columns `practice_delivery_status`, `practice_rollout_revision` and `practice_deliver_to_merged` of the table `workspace`. A workspace that paused feedback stays paused. The variable `PRACTICE_REVIEW_DELIVER_TO_MERGED` has no effect any more.
