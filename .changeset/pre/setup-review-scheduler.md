---
"hephaestus": patch
---

Adds the setting `PRACTICE_REVIEW_SETUP_SCHEDULE_ENABLED` (`hephaestus.practice-review.setup-schedule.enabled`), off by default. Leave it off. It prepares a later release that moves scheduled scans to review setups. Until then, scheduled scans start as before, and turning it on starts a second set of scheduled scans.
