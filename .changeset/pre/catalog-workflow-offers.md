---
"hephaestus": patch
---

Workspace admins can compare a catalog update with their practice and see which workflow files would change or disappear.
They can keep local changes, open a declined offer again, or reset the practice after a preview.
An MCP client needs `practices:publish` to add catalog practices or groups, accept or decline an offer, or reset a practice.
A connected client loses access to `adopt_catalog_practice`, `adopt_catalog_group` and `reset_practice`.
A workspace admin must connect the client again and allow publishing.
