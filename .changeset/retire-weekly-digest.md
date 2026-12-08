---
"hephaestus": minor
---

Hephaestus no longer writes the weekly digest.
The weekly digest section is gone from user settings, and the Monday digest, its Slack note and its email are gone.
Digests that Hephaestus already wrote stay in your conversation as history, and erasure, export and retention still cover them.
The notification preferences of the API no longer carry the `weeklyDigest` and `weeklyDigestAvailable` fields, and the update call no longer accepts `weeklyDigest`.
Old Slack notes keep a **Turn off weekly digest** button that does nothing now.

**Operators:** This upgrade is a stopped upgrade. Stop every role, run the migration, then start all roles on the new release. A server of the previous release can still queue and send a weekly digest, and the migration ends that work. See *Stop every role before the weekly digest is retired* in the migration guide.
