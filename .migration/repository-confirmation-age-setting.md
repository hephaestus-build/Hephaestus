#### 🔴 Move the setting for the age of a repository confirmation

- **When:** before the window
- **Action:** If your site values contain `config.publicActivity`, move `repositoryVisibilityMaxAge` to `config.sync.repositoryConfirmationMaxAge` in the values for the target release.

The setting limits how long the last confirmation counts that a repository is public, or who can read it. The default stays 48 hours.
If your site values do not contain `config.publicActivity`, do nothing.

The running release does not know the new key, and the target chart refuses the old one. Change the values file for the target release only.
If you set the environment variable outside the chart, rename it together with the upgrade. The server ignores the old name.

| Where | Before | After |
| --- | --- | --- |
| Site values | `config.publicActivity.repositoryVisibilityMaxAge` | `config.sync.repositoryConfirmationMaxAge` |
| Environment variable | `HEPHAESTUS_PUBLIC_ACTIVITY_REPOSITORY_VISIBILITY_MAX_AGE` | `HEPHAESTUS_SYNC_REPOSITORY_CONFIRMATION_MAX_AGE` |
| Property | `hephaestus.public-activity.repository-visibility-max-age` | `hephaestus.sync.repository-confirmation-max-age` |
