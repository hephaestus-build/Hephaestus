#### 🔴 Take a verified backup before stored tool outputs are removed

- **When:** before the window
- **Action:** Take and verify a [database backup](https://docs.hephaestus.build/admin/backup-restore). Count the stored outputs.

The upgrade replaces each output of a context tool that an earlier release stored in a conversation by a note of what was read or run, and when.
It also replaces the text of each stored conversation summary, because a summary can quote such an output.
Messages, answers and deleted entries do not change.
If the migration fails, follow [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails).

In a measurement, the conversion of 100,000 outputs of about 8 KB each took between five and six minutes.
In phase 2 of a [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades), the servers stay stopped during this time.
On a pull-based host, the new server starts beside the migration. It waits up to 10 minutes for it, and then stops and starts again.
Before the upgrade, count the outputs in the database:

```sql
SELECT count(*) FROM conversation_entry
WHERE kind = 'TOOL_RESULT' AND redacted_at IS NULL
  AND payload -> 'message' ->> 'toolName' IN ('read', 'bash', 'load_context', 'fetch_context');
```

If the count is above 500,000, set a longer `--timeout` than `45m` in phase 2 of the stopped upgrade.
On a pull-based host with a count above 100,000, keep the timer stopped and do the stopped upgrade by hand.

A rollback of the migration stops, because the removed text cannot be made again. Only the backup from before the upgrade can bring it back.
