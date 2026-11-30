---
"hephaestus": minor
---

The workspace MCP tools now fit what an admin's client can read, and they help it find what it needs:

- **`list_reviews`** counts each review's practices by status, so a page no longer reaches about 50 KB, which a client cut or refused. Use **`get_review`** to read each practice of one review with its reason code.
- **`list_reviews`** takes the filters of the web app's review list: status, queue state, item, practice, group, kind, time range and order. A client finds the failed reviews, the reviews that wait now, or the reviews of one pull request in one call.
- An item reference names its repository, such as `acme/api#12`. Before, it was only `#12`.
- **`list_catalog_practices`** no longer returns why a practice matters: **`preview_catalog_practice`** returns that text. **`list_practices`** returns pages of 40 and **`list_members`** pages of 50, each with `page` and `hasMore`.
- A connecting client gets instructions that say which tool starts each task. A refusal for a missing role says what to do next.

A client that read the removed fields must read them from the tool for one review or one practice.
