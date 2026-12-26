---
"hephaestus": minor
---

Confirm deletion of the practice, draft or group that you reviewed. If it changes, review it again before you delete it.

**Operators:** Update clients that delete practices, drafts or groups. HTTP clients must send the `etag` from the response body in `If-Match`. AI clients must pass `etag` to `remove_practice` and `remove_practice_draft`.
