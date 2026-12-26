#### 🔴 Stop every role and update callers of the review settings

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop each role, run the migration, then start each role on the new release.

The migration copies the repository mode, the people mode and the version of each workspace into `review_settings`.
It checks each copy before it removes `review_scope_repositories`, `review_scope_people`, `practice_config_version` and `practice_cooldown_minutes` from `workspace`.
It discards the old wait times. Remove `PRACTICE_REVIEW_COOLDOWN_MINUTES` if you set it.
The wait between requests for a review of the same work is now 15 minutes.

**API callers** must replace `/practices/review-settings` after `/workspaces/{workspaceSlug}` as follows.

| Method | New path after the workspace |
| --- | --- |
| `GET`, `PATCH` | `/admin/review-settings` |
| `POST` | `/admin/review-settings/scope-preview` |

Read the settings first. Send the returned `ETag` in `If-Match` with each `PATCH`.
A stale tag returns 412. A missing tag returns 428.
Remove `cooldownMinutes`, `cooldownMinutesOverride` and `reset` from callers.
To reset the scope, send `ALL` for both modes and empty lists for `selectedRepositories` and `accountIds`.

**Diagnosis login.** If you use `hephaestus_reader`, run [the reader setup](https://docs.hephaestus.build/admin/monitoring#give-read-access-for-diagnosis) again.
Read the version from `diagnosis.review_settings()`.

**If the migration stops or you need the previous release**, restore the database first.
Follow [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails).
A Helm rollback does not restore the columns or the wait times.
