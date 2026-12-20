---
"hephaestus": minor
---

Your mentor now writes the feedback of your reviews, in every workspace. For your pull or merge request, it decides what to say on the work. It also writes the feedback on your practice page. For an issue that you opened and a pull request review that you wrote, it writes only on your practice page. This needs a linked account and an AI choice.

Without them, the feedback on a pull or merge request says only what the work itself shows. An issue or a pull request review then keeps its observations. Your feedback modes and the **Post on the work** switch decide what is posted, as before. The conversation no longer gets an automatic note after each review. You can ask your mentor about any review there.

Hephaestus sends no feedback about another role, such as the person who merged or an assignee. Such a practice still records its observations. If you hold that role yourself, such as when you merged your own work, the observation stays on your Practice profile.

**Operators:** This is a stopped upgrade. Stop every role, then start all roles on the new release. Then no older server chooses the old producer after the change. The settings `hephaestus.practice-review.feedback-producer.allow-mentor-before-advice-erasure` and `hephaestus.practice-review.feedback-producer.mentor-workspace-ids` are removed. See _Stop every role: the mentor becomes the default_ in the migration guide. A review whose practices are all about another role, such as the person who merged, counts in `agent_job_feedback_producer_total` as `observations` with the reason `about_another_role`.

The mentor now takes up sealed reviews by default, of people and of project teams. To pause it, set the chart value `config.mentorReviewEnabled` to `false`, or `HEPHAESTUS_MENTOR_REVIEW_ENABLED=false` outside the chart. A pause means no feedback: no other producer writes instead. A review that waits longer than two hours gets no feedback, on the work or on the practice page. Pause the mentor only for a short stop.
