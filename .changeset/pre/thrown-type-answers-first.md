---
"hephaestus": patch
---

An error now always names the problem that Hephaestus found, not a lower-level cause of it. The API returns the documented status again in these cases:

- `503` with `Retry-After` when the preparation of a review meets a change by another request. The review then tries again. Before, the review attempt ended.
- `412` when you add a catalog practice or group that is gone. Reload the page.
- `412` when two requests save the same email subscriptions at the same time. Reload the page, then save again.
- `400` when Outline refuses a new API key. Use another key. Before, the error said that Hephaestus could not reach the Outline server.
- `500` when Hephaestus cannot read a stored passkey. Before, the error said that your passkey response was not valid.

Tools of the Hephaestus MCP server give the same reasons as the web app.
