---
"hephaestus": minor
---

**Operators:** Stop every role and verify the database backup before the upgrade. The migration removes the unused question inbox and its delivery records. The provider event inbox no longer has producer and author columns. The release removes the missing answer text alert and its counter, the `mentor_requests_already_answered_total` counter, and the `binding` and `grant` values of the `guard` label on `mentor_authority_busy_total`.

An earlier server could store runtime records for personal and work-place reviews when it enabled `hephaestus.practice-review.feedback-producer.allow-mentor-before-advice-erasure` and listed workspaces in `mentor-workspace-ids`. The question inbox migration deletes those runtime records. Only servers that enabled the setting can lose these records. This migration leaves reviews, results and feedback texts in place. The earlier review-writer change removed both settings.
