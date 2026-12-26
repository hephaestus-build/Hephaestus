---
"hephaestus": minor
---

In **Review settings**, two admins can change the review scope and the default feedback mode at the same time. Both changes are saved. If both change the scope, the second admin must check the latest settings and try again.

**Time between reviews** is gone. After someone requests a review, another request for the same work must wait 15 minutes. A review that stopped because an admin turned practices off does not start this wait.

**API clients** must use `/workspaces/{workspaceSlug}/admin/review-settings` for `GET` and `PATCH`. Use `POST` at that address with `/scope-preview` for a preview. The old address `/workspaces/{workspaceSlug}/practices/review-settings` is gone. Send the latest `ETag` in `If-Match` with each change. The tool `get_review_settings` no longer returns `cooldownMinutes`.

**Operators:** Stop every role for this upgrade. The migration moves both scope modes and the version from `workspace` to `review_settings`. Remove `PRACTICE_REVIEW_COOLDOWN_MINUTES` if you set it.
