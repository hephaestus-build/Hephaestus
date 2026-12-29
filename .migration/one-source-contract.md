#### 🔴 Stop every role before you upgrade practice definitions

- **When:** before the window, in the window
- **Action:** Verify a database backup. Stop every role before you run the migration. Start all roles with the new release.

The migration removes `reads.contract` and `scan.reads.contract` from stored practice versions, catalog entries and comparison bases.
Only the pre-upgrade backup retains the source contract version of each earlier practice version.
The migration keeps the source names and the meaning of each version.
The previous release requires the removed fields.
To return to that release, stop every role and restore the verified pre-upgrade backup.

Remove the `contract` line from both sets of reads in practice files and API requests before you send them to the new release.
