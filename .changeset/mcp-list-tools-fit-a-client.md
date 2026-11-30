---
"hephaestus": minor
---

The workspace MCP list tools now fit what a client takes as one tool output. **`list_reviews`** counts each review's practices by status. Before, it listed every practice, and one page could reach about 50 KB, which a client cut or refused. Use **`get_review`** to read each practice of one review with its reason code. **`list_catalog_practices`** no longer returns why a practice matters: **`preview_catalog_practice`** returns that text. **`list_practices`** now returns pages of 50 practices with `page` and `hasMore`, and **`list_members`** returns pages of 50 members. A client that read the removed fields must read them from the tool for one review or one practice.
