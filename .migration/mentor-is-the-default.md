#### 🔴 Stop every role: the mentor becomes the default

- **When:** in the window
- **Action:** Stop every role, then start all roles on the new release. Remove the two `hephaestus.practice-review.feedback-producer` settings if you set them.

From this release on, each new review of a pull or merge request author's work goes to the mentor in every workspace.
A backfill, and a review of a reviewer's practices, keep their current producer.
An older server that still runs would choose the old producer for some of these reviews, so no older server may run beside the new one.
A review that an earlier release already pinned keeps its producer.

The mentor's review runner is on by default.
To pause it, set the chart value `config.mentorReviewEnabled` to `false`, or `HEPHAESTUS_MENTOR_REVIEW_ENABLED=false` outside the chart.
While it is paused, the mentor writes no feedback, and new reviews do not fall back to the old producer. A paused mentor keeps each review waiting in its inbox.
A copy on the work whose deadline passes during the pause is not posted, and the review records why.

The settings `hephaestus.practice-review.feedback-producer.allow-mentor-before-advice-erasure` and `hephaestus.practice-review.feedback-producer.mentor-workspace-ids` no longer exist.
Remove them from your values. The server ignores them if they stay.
