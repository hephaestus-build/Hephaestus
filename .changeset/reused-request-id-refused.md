---
"hephaestus": patch
---

Hephaestus now refuses a question that reuses the identifier of a different earlier question. Before, it returned the earlier question as if it were the new one, and the new question was never asked.

API clients: `POST /workspaces/{workspaceSlug}/conversation/turns` answers `409` (`conversation-rejected`) when `requestId` belongs to a question with other text or attachments. A repeat with the same text and attachments still returns the first submission. The OpenAPI descriptions say so.
