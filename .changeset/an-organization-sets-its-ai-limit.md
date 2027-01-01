---
"hephaestus": minor
---

An organization admin now sets the shared-model budget of each workspace, and can set one monthly AI limit for the whole organization, on the new AI budget page. A call must fit every limit, so a workspace can only spend less than the organization allows. An instance admin keeps the installation budget and the default for new workspaces, but can no longer change the budget of one workspace. Scripts that call the workspace budget API need the account of an organization admin. They read workspace costs from `/api/admin/llm/organization-usage`, because `/api/admin/llm/usage` no longer lists workspaces.
