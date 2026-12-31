---
"hephaestus": minor
---

Each Outline connection has its own list of collections in the API, at `/workspaces/{workspaceSlug}/connections/{connectionId}/collections`. Workspace admins see the name and the state of each collection there, and can include up to 20 collections at once. If Outline does not show one of them to the connection, Hephaestus includes the others and says why it refused that one. Before a removal, admins see which types of work go and what stays. The list no longer says how many documents a collection has. The former address `/workspaces/{workspaceSlug}/outline/collections` is gone.
