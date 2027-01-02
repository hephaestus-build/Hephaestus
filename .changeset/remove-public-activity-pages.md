---
"hephaestus": minor
---

Public activity pages are removed. A page that a workspace published is no longer reachable: its address shows the sign-in page, and members then open their workspace. The settings for these pages are gone from the workspace, from the instance and from **Privacy** in your own settings, and so are the notice that asked you to choose and the **Public activity** column of **Members**.

Hephaestus deletes the stored settings of the workspaces and of the instance for these pages, and your own choice. The export of your data no longer shows that choice. The **Statistics** page does not change.

API clients must stop reading `items[].publishesPublicActivity` from `GET /workspaces` and `publicActivityEnabled` from `GET /workspaces/{workspaceSlug}`.
