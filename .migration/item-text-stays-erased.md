#### 🔴 Stop every role before item text stays erased

- **When:** in the window
- **Action:** Use the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start all roles on the new release.

From this release on, each issue, pull request, milestone, comment, review and review comment that an erasure redacted keeps a mark. A provider refresh cannot write the erased text back. The new server's upserts carry the mark. A server of the previous release does not, so its refresh can clear the author that the mark needs and write the text back. Thus, old and new servers cannot run together.

The migration marks the items that hold an erasure's output, and it erases the text of each item that still names an erased person. The items of a person whose erasure is still running or stopped stay for that erasure. The rollback stops at this correction, and Liquibase rolls back in reverse order, so the new column and triggers stay too. To undo the upgrade, restore the verified pre-upgrade database backup.
