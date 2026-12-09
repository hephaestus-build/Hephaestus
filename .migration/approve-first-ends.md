#### 🔴 Stop every role: Approve first ends and unsent drafts close

- **When:** before the window, in the window, after the upgrade
- **Action:** Take a verified database backup, stop every role, run the migration, then count the retained rows as this entry describes.

The migration closes Approve first in one step.
Every Approve first default, group and practice, and every unset default, becomes Automatic with the work copy off.
Each draft that waited for approval and had no started write closes with the stop reason `APPROVAL_RETIRED`. Hephaestus never posts it.
A copy with a started write keeps its receipt, readback and correction. Past approval decisions stay as history.
No migration step reverses the data change, so restore the backup to go back.

Run these read-only queries before the upgrade and after it.
Before the upgrade, the first query counts the drafts that close. After the upgrade, it returns 0 and the second query returns that number.

```sql
SELECT count(*) AS drafts_to_close
FROM feedback f
WHERE f.state = 'AWAITING_APPROVAL'
  AND f.destination = 'ON_WORK'
  AND NOT EXISTS (
    SELECT 1 FROM feedback_copy c
    WHERE c.feedback_id = f.id
      AND c.workspace_id = f.workspace_id
      AND (c.write_started_at IS NOT NULL
           OR c.state IN ('WRITE_STARTED', 'POSTED', 'FAILED', 'RETRACTED')));

SELECT count(*) AS drafts_closed FROM feedback WHERE stop_reason = 'APPROVAL_RETIRED';

SELECT
  (SELECT count(*) FROM workspace
    WHERE practice_default_feedback_mode = 'APPROVE_FIRST'
       OR practice_default_feedback_mode IS NULL) AS workspaces_to_rewrite,
  (SELECT count(*) FROM practice_group WHERE feedback_mode = 'APPROVE_FIRST') AS groups_to_rewrite,
  (SELECT count(*) FROM practice WHERE feedback_mode = 'APPROVE_FIRST') AS practices_to_rewrite;
```

Before the upgrade, run this query too. It counts the explicit Automatic overrides that posted on the work before and stop posting after the upgrade:

```sql
SELECT
  (SELECT count(*) FROM practice_group g JOIN workspace w ON w.id = g.workspace_id
    WHERE g.feedback_mode = 'AUTOMATIC'
      AND (w.practice_default_feedback_mode = 'APPROVE_FIRST'
           OR w.practice_default_feedback_mode IS NULL)) AS automatic_groups_that_stop_posting,
  (SELECT count(*) FROM practice p JOIN workspace w ON w.id = p.workspace_id
    WHERE p.feedback_mode = 'AUTOMATIC'
      AND (w.practice_default_feedback_mode = 'APPROVE_FIRST'
           OR w.practice_default_feedback_mode IS NULL)) AS automatic_practices_that_stop_posting;
```

The workspace switch is off after the upgrade, so the work copy of each such group and practice turns off too.
That result is safe, but those scopes post nothing on the work until an admin turns on **Post on the work** for the workspace.
Their own mode and switch stay as they were.
The migration does not change them.

Before the upgrade, the third query counts the scopes that change. After the upgrade, it returns 0 in every column.
This query then counts the work copies that are off. Each column equals the number that the third query counted before:

```sql
SELECT
  (SELECT count(*) FROM workspace WHERE work_copy_enabled = false) AS workspaces_off,
  (SELECT count(*) FROM practice_group WHERE work_copy_enabled = false) AS groups_off,
  (SELECT count(*) FROM practice WHERE work_copy_enabled = false) AS practices_off;
```

Work copies stay off until an admin turns them on again with the **Post on the work** switch under **Feedback mode**, or with the `workCopyEnabled` field of the review settings API.
