#### 🔴 Stop every role before the outbox check for open comment edits

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades).

Before the window, run this read-only query on the database of the previous release.
The count uses the same conditions as the migration.

```sql
SELECT count(*)
  FROM public.agent_action a
 WHERE a.ended_at IS NULL
   AND (a.kind = 'EDIT_FEEDBACK'
        OR (a.kind = 'DELIVER_FEEDBACK' AND a.idempotency_key LIKE '%:READBACK')
        OR (a.kind = 'WORK_COMMENT' AND to_jsonb(a)->>'operation' IN ('EDIT', 'READBACK')));
```

In the window, stop every role. Verify the database backup. Run the migration.
If the check finds an open comment edit or readback, it stops the upgrade before any database change.
If the check passes, the migration also updates live actions that skipped their restore check.
It repeats removals of Slack replies and corrections to comments on the work, which can run safely after the hold lifts.
It gives each other such action a new check. It leaves withdrawn actions as they are.
After the upgrade succeeds, start every role on the new release.

Silent Mode can hold a write that started.
A prior write with an unknown result can also block later work on the same target.
See the entry for `HephaestusWorkCopyLaneBlocked` and **Check delivery** in the [1.0.0-rc.31 runbook](https://github.com/hephaestus-build/Hephaestus/blob/v1.0.0-rc.31/docs/admin/production-operations-runbook.mdx#feedback-delivery-and-the-outbox).
If a write is unsafe or the provider cannot give proof, keep the hold and ask for help.
After the upgrade, **Check delivery** can still verify a past edit at its recorded address.

If the check stops the upgrade, start every role on the previous release.
Let the open actions finish before you try the upgrade again.
If you go back after the check passes, restore the verified backup before you start the previous release.
