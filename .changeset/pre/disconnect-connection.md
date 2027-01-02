---
"hephaestus": minor
---

A disconnect now names the state of the connection that the page shows. If another admin disconnected and connected the integration again in the meantime, Hephaestus keeps the new connection and its data, and asks you to reload the page.

**Operators:** If your own program disconnects an integration through the API, send `DELETE /workspaces/{workspaceSlug}/connections/{id}` with `If-Match`. The request that changed the state of a connection is gone.
