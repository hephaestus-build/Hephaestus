---
"hephaestus": minor
---

Our work no longer offers weekly check-ins. You can still get your saved check-ins through a data access request. **Forget goal** deletes the ones linked to that goal. Earlier weekly digests stay in your conversation as messages with their dates. The list of feedback in each digest is gone. A recap that Hephaestus wrote stays in the conversation. Hephaestus does not use the digest date line in later answers.

If you prepared a download that contains a weekly digest, request a new download after the upgrade.

The API no longer has the check-in and first agreement endpoints, the `digest` field or the `DIGEST` message kind.

**Operators:** Stop every role and verify the database backup before the upgrade. Restore that backup to recover the earlier lists of feedback.
