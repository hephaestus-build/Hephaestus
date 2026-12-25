---
"hephaestus": minor
---

The upgrade converts stored webhook events. You can still replay failed events. Hephaestus holds a GitLab event if it cannot verify which webhook sent it.

**Operators:** Stop every role before the migration. Start all roles on the new release after the migration succeeds.
