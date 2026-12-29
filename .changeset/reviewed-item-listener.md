---
"hephaestus": patch
---

The upgrade routes pending notifications about completed reviews to the new listener. Slack still marks a thread as reviewed only if its version matches the review.

**Operators:** Stop every role before the migration. Start all roles on the new release. An older server can save notifications under a name that the new release cannot read.
