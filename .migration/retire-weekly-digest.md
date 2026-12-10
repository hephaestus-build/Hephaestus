#### 🔴 Stop every role before the weekly digest is retired

- **When:** in the window
- **Action:** Use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start all roles on the new release.

The migration deletes the weekly digest subscriptions and removes `WEEKLY_DIGEST` from the check on the subscription kind. A server of the previous release refuses to write or read a subscription of that kind. The migration also ends the weekly digest work that has not finished. It withdraws each waiting digest email and Slack note. It ends as uncertain each email or note whose send may have started. It cancels each queued or leased digest run, and it stops that run's turn. Finished digests, their messages and every other row stay. Restore the verified pre-upgrade database backup to undo the migration.
