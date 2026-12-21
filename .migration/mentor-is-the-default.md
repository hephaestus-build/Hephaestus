#### 🔴 Stop every role: the mentor becomes the default

- **When:** in the window
- **Action:** Stop every role, then start all roles on the new release. Remove the two `hephaestus.practice-review.feedback-producer` settings if you set them.

From this release on, the mentor writes the feedback of every new review in every workspace.
That covers the reviews of a pull or merge request, an issue and a pull request review.
An older server that still runs would choose the old producer for these reviews, so no older server may run beside the new one.
A review that an earlier release already gave to the old feedback composer gets no new feedback. Its results stay available.

The mentor now takes up sealed reviews by default, also those of project teams.
To pause it, set the chart value `config.mentorReviewEnabled` to `false`, or `HEPHAESTUS_MENTOR_REVIEW_ENABLED=false` outside the chart.
A pause means no feedback: no other producer writes instead.

The mentor takes up a review only within two hours after its seal. It takes up the first reviews within a minute after it is on again.
A review that waits longer gets no feedback from the mentor.
Its event records `EXPIRED`, or, if the mentor took the review up before the pause, its request ends `NOT_RUN`.
Pause the mentor only for a short stop.

The settings `hephaestus.practice-review.feedback-producer.allow-mentor-before-advice-erasure` and `hephaestus.practice-review.feedback-producer.mentor-workspace-ids` no longer exist.
Remove them from your values. The server ignores them if they stay.
