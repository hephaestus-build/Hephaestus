---
"hephaestus": minor
---

Public activity pages are removed. A page that a workspace published is no longer reachable: its address shows the sign-in page, and members then open their workspace. The settings for these pages are gone from the workspace, from the instance and from **Privacy** in your own settings, and so are the notice that asked you to choose and the **Public activity** column of **Members**.

Hephaestus deletes no stored choice. The choices stay in the database unused, and the export of your data still includes your own choice. The **Statistics** page does not change.

API clients must stop reading `items[].publishesPublicActivity` from `GET /workspaces` and `publicActivityEnabled` from `GET /workspaces/{workspaceSlug}`.

**Operators:** remove `config.publicActivity.enabled` from your site values before the upgrade, also when it is `false`. The chart now refuses it. Keep `config.publicActivity.repositoryVisibilityMaxAge` if you set it: it still limits how long a confirmed repository counts. If your privacy notice describes the public activity page, remove that text after the upgrade.
