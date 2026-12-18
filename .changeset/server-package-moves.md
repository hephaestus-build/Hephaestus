---
"hephaestus": patch
---

The upgrade updates the saved deliveries for account exports and deletion requests to the new server packages. Pending deliveries resume when every role runs the new release. Each delivery runs at least once. A delivery that a server sends while the migration updates it can run a second time. The export, the deletion record and the deletion sweep each give the same result when they run again.

**Operators:** Stop every role for the upgrade. Run the migration before starting the new release. A server of the previous release that still runs after the migration saves deliveries under names that the new release cannot read. An account export then stays pending, and a failed account deletion leaves no record for erasure recovery.
