---
"hephaestus": minor
---

In **Review settings**, an admin can change the workspace default for feedback while another admin changes what Hephaestus reviews or whether feedback is sent. Both changes are now saved. If two admins change the same settings at once, the page still refuses the second change, says which settings it refused, and keeps what was typed.

**AI clients:** The new tool `get_practice_settings` returns the default feedback mode. `get_review_settings` no longer returns it.

**API clients:** The default feedback mode and its switch for the copy on the work move from `/practices/review-settings` to `/practice-settings`.

**Operators:** Stop every role for the upgrade. The migration moves the two values of each workspace into the table `practice_settings` and removes the columns `practice_default_feedback_mode` and `work_copy_enabled` of the table `workspace`. Each value stays the same, also when nobody chose a mode.
