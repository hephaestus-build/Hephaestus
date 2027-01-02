---
"hephaestus": minor
---

Hephaestus now keeps one record for each GitHub issue of a report from **Send feedback**, also when the report is published, made private and published again. An export lists each recorded issue, and an erasure cleans up each one. An erasure still searches GitHub for an issue that has no record, for example of a report from before this release or after a restore. If the first issue of a report must exist but is not found, a step in **Needs action** names the marker to look for.

The step in **Needs action** for a cleaned-up issue now asks you to delete the issue, because the timeline on GitHub still shows the earlier title.

**API clients:** The list of sends that wait for a check after a restore no longer returns the kinds `PUBLISH_REPORT`, `CLEANUP_ISSUE` and `TRANSFER_ISSUE`. These sends now have the kind `FILE_ISSUE`.

**Operators:** Stop every role for the upgrade, and verify the database backup before the migration. The migration moves the issue numbers and the unfinished cleanups of reports into the table `agent_action`, and removes the table `product_feedback_cleanup`.
