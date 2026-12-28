---
"hephaestus": minor
---

An admin's MCP client can now publish a practice version and choose the version that reviews use, also for a practice that is already in use. `save_practice_draft` saves a practice folder with its workflow package. `publish_practice` publishes a version. For one that was not tried, it needs your confirmation. `use_practice_version` puts a published version in use or goes back to an earlier one.

**MCP clients:** `use_practice_version` replaces `put_practice_in_use`, after `publish_practice`. `update_practice` no longer changes who reviews a practice in use directly: it saves a version that waits until a client or an admin puts it in use. `save_practice_draft` needs `expectedVersionId` for a practice that exists. A client that is already connected needs a new connection before it can publish.
