---
"hephaestus": patch
---

Removes the setting `PRACTICE_REVIEW_SETUP_SCHEDULE_ENABLED` (`hephaestus.practice-review.setup-schedule.enabled`). It started nothing. Hephaestus ignores the setting where it is still set. Recurring checks of pull requests, issues and repositories run as before.
