#### 🔴 Remove `config.publicActivity.enabled` from the site values

- **When:** before the window, after the upgrade
- **Action:** Delete `config.publicActivity.enabled` from `site.yaml`, also when it is `false`. After the upgrade, remove the public activity page from your privacy notice.

Hephaestus has no public activity pages. The chart refuses the removed value.

| Where | Before | After |
| --- | --- | --- |
| Site values | `config.publicActivity.enabled` | removed |
| Environment variable | `HEPHAESTUS_PUBLIC_ACTIVITY_ENABLED` | removed |

**Before the upgrade,** delete the value from `site.yaml`. With the pull-based deployment, delete it from `/etc/hephaestus/chart.yaml`.
The running release also accepts a file without it.
Keep `config.publicActivity.repositoryVisibilityMaxAge` if you set it. It limits how long the last confirmation of the readers or the visibility of a repository counts.

**After the upgrade,** the address of a published page shows the sign-in page.
If your privacy notice, your record of processing or an agreement with a staff representation describes the page, remove that text.
An API client that calls one of these paths gets an error, so remove the calls:

- `/api/public/workspaces/{slug}/activity` and each path below it
- `/api/workspaces/{workspaceSlug}/public-activity`
- `/api/admin/settings/public-activity`
- `/api/user/public-activity` and the path below it

API clients must stop reading `items[].publishesPublicActivity` from `GET /workspaces` and `publicActivityEnabled` from `GET /workspaces/{workspaceSlug}`.

The upgrade deletes no stored setting and no stored choice of a person. They stay in the database unused, and a person's data export still includes their choice.
The **Statistics** page and its settings do not change.
