#### 🔴 Stop every role: the mentor becomes the default

- **When:** in the window
- **Action:** Stop every role, then start all roles on the new release. Remove the two `hephaestus.practice-review.feedback-producer` settings if you set them.

From this release on, each new review of a pull or merge request that checks only its author's practices goes to the mentor in every workspace.
A backfill, and a review that also checks practices for the assignee or for the person who merges, keep their current producer.
An older server that still runs would choose the old producer for some of these reviews, so no older server may run beside the new one.
A review that an earlier release already pinned keeps its producer.

The mentor's review runner is on by default.
To pause it, set the chart value `config.mentorReviewEnabled` to `false`, or `HEPHAESTUS_MENTOR_REVIEW_ENABLED=false` outside the chart.
While it is paused, the mentor writes no feedback, and new reviews do not fall back to the old producer.
The mentor takes up a review only within two hours after its seal. It takes up the first reviews within a minute after it is on again.
A review that waits longer gets no feedback from the mentor.
Its event records `EXPIRED`, or, if the mentor took the review up before the pause, its request ends `NOT_RUN`.
Pause the mentor only for a short stop.

The settings `hephaestus.practice-review.feedback-producer.allow-mentor-before-advice-erasure` and `hephaestus.practice-review.feedback-producer.mentor-workspace-ids` no longer exist.
Remove them from your values. The server ignores them if they stay.
