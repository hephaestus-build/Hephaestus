---
"hephaestus": minor
---

The weekly digest has ended.
If you had it on, you no longer get the Monday digest, its Slack note or its email, and the weekly digest section is gone from user settings.
To get a weekly message from Hephaestus, turn on the weekly reflection under **Our work**: add a check-in on a day and at a time that you choose.
Digests that you already got stay in your conversation as history, and erasure, export and retention still cover them.
A **Turn off weekly digest** button on an old Slack note now tells you that the digest has ended.
The notification preferences of the API no longer carry the `weeklyDigest` and `weeklyDigestAvailable` fields, and the update call no longer accepts `weeklyDigest`.

**Operators:** This upgrade is a stopped upgrade. Stop every role, run the migration, then start all roles on the new release. A server of the previous release can still queue and send a weekly digest, and the migration ends that work. See *Stop every role before the weekly digest is retired* in the migration guide.
