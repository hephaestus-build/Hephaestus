#### 🔴 Take a verified backup before stored tool outputs are removed

- **When:** before the window
- **Action:** Take and verify a [database backup](https://docs.hephaestus.build/admin/backup-restore). Count the stored outputs.

The upgrade replaces each output of a context tool that an earlier release stored in a conversation by a note of what was read or run, and when.
It also replaces the text of each stored conversation summary, because a summary can quote such an output.
Messages, answers and deleted entries do not change.
The migration commits after each 1,000 entries, so an upgrade that stops can run again.

In a measurement, the conversion of 100,000 outputs of about 8 KB each took between five and six minutes.
While a migration runs, the servers start no new reviews or answers.
A new server waits up to 10 minutes for the migration, and then stops and starts again.
Before the upgrade, count the outputs in the database:

```sql
SELECT count(*) FROM conversation_entry
WHERE kind = 'TOOL_RESULT' AND redacted_at IS NULL
  AND payload -> 'message' ->> 'toolName' IN ('read', 'bash', 'load_context', 'fetch_context');
```

If the count is above 100,000, upgrade with the [database maintenance](https://docs.hephaestus.build/admin/maintenance#database-maintenance) procedure.
Skip phase 2: the database itself does not change. Phase 3 is the upgrade to this release.
Then no server waits for the migration.

A rollback of the migration stops, because the removed text cannot be made again. Only the backup from before the upgrade can bring it back.
