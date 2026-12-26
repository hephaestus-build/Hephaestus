---
"hephaestus": minor
---

You can edit and sort practice groups with the slugs `order` and `reorder`.
If you call the API, replace `PATCH /workspaces/{workspaceSlug}/practice-groups/reorder` with `PUT /workspaces/{workspaceSlug}/practice-groups/order`.
Send the same list of group slugs.
