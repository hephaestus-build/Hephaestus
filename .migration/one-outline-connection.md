#### 🔴 Leave one Outline connection in each workspace

- **When:** before the window, in the window
- **Action:** Before the window, run the query below. In each workspace that it lists, disconnect Outline connections until one is left. In the window, run the query again after every role has stopped.

The migration stops if a workspace holds more than one Outline connection that is not disconnected.
A suspended connection counts too.
The migration chooses none and changes no connection. Its message does not name the workspace. The query does.

```sql
SELECT w.slug, w.status, c.id, c.state, c.config->>'serverUrl' AS server, c.created_at
FROM connection c JOIN workspace w ON w.id = c.workspace_id
WHERE c.kind = 'OUTLINE' AND c.state <> 'UNINSTALLED'
  AND c.workspace_id IN (
    SELECT workspace_id FROM connection
    WHERE kind = 'OUTLINE' AND state <> 'UNINSTALLED'
    GROUP BY workspace_id HAVING count(*) > 1)
ORDER BY w.slug, c.created_at;
```

If the query returns no row, do nothing.

On the previous release, a disconnect of one connection erases the mirrored documents, the selected collections and the feedback of both.
It also removes the answers in conversations that used these documents.
The feedback and the answers do not come back. Take a database backup first if you need it.

1. If Outline is turned off for your instance, turn it on. Without it, the server refuses the disconnect.
2. If the status of the workspace is `SUSPENDED`, [resume it](https://docs.hephaestus.build/user/workspace#resume-a-suspended-workspace) first.
   If GitHub suspended the app, unsuspend the installation in GitHub instead.
3. In the workspace, open **Administration → Integrations → Outline**. The page shows one connection at a time.
4. Select **Disconnect Outline**. The page then shows the other connection.
5. To keep the connection that is left, select its collections again. The next sync brings their documents back.
   If the query shows its state as `SUSPENDED`, the page offers no collections. Disconnect it too, then connect that server again.
6. To use the other Outline server instead, disconnect this connection too, then connect that server.

In the window, run the query again after every role has stopped and before the migration starts.
If it returns a row, start the previous release again, disconnect as above, and start the window again.

**Recover when the migration stops.** Earlier migrations of the release can be committed by then.
Running the migration again stops again, and the previous release must not run on that database.

1. Keep every role of the new release stopped.
2. Follow [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails). Restore the final restore point that you took after the previous release stopped, and start the previous release.
3. Run the query, and disconnect as above until it returns no row.
4. Stop the previous release, and take and verify a new final restore point. Use only this one from now on: an earlier one brings the erased documents back.
5. Start the stopped upgrade again.
