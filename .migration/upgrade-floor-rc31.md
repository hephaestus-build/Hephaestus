#### 🔴 Upgrade to 1.0.0-rc.31 first from an older release

- **When:** before the window
- **Action:** If the installed release is older than 1.0.0-rc.31, upgrade to 1.0.0-rc.31 first, as the [upgrade path](https://docs.hephaestus.build/admin/compatibility-policy#upgrade-path) describes.

The migration refuses a database from a release before 1.0.0-rc.31 before it writes anything.
It logs `database.migration.below_upgrade_floor` and names the release to install. The installed release can keep running.
A release before 1.0.0-rc.26 needs 1.0.0-rc.26 before 1.0.0-rc.31. The upgrade path lists each step.
