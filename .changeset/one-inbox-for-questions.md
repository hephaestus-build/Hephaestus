---
"hephaestus": minor
---

**Operators:** Stop every role and verify the database backup before the upgrade. The migration removes the unused question inbox and its delivery records. The provider event inbox no longer has producer and author columns. The missing answer text alert and its counter are removed.

An earlier server could store runtime records for personal and work-place reviews when it enabled `hephaestus.practice-review.feedback-producer.allow-mentor-before-advice-erasure` and listed workspaces in `mentor-workspace-ids`. The upgrade deletes those runtime records. Only servers that enabled the setting can lose these records. Reviews, results and feedback texts stay. The earlier review-writer change removed both settings.
