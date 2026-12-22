#### 🔴 Stop every role to upgrade the server and web app together for Practice reviews

- **When:** before the window, in the window, after the upgrade
- **Action:** Ask admins to remove any mark on a personal observation that they want to undo. Schedule a short [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades) outside peak hours. During the stop, upgrade the server and web app together. After the upgrade, ask admins to reload open Practice reviews tabs.

The Observations and Problems tabs and their counts leave out personal reviews to keep a person's learning history private.
Workspace admins and owners can still read operational findings and findings from teams they belong to.
People can read their own observations in their Practice profile.

If you use the Practice reviews API, expect shorter lists.
Requests that read or mark a personal result or problem return 404.
So does a trace that starts at a personal review, result or problem.
Review traces of work and feedback leave out links to personal findings.
The Reviews tab, the details of a piece of work and its API trace still list personal reviews with counts by outcome.
Feedback details can still show the outcome, severity and summary of each observation behind a piece of feedback.

Existing marks stay in history and keep their effect.
An incorrect mark on a personal observation still withholds the feedback that rests on it.
Before the upgrade, an admin can undo the mark with **Remove mark** on the observation.
After the upgrade, the web app cannot open that observation.
An admin can then remove the mark only through the API, with a `DELETE` request to `/api/workspaces/{workspaceSlug}/practices/reviews/results/{resultId}/marks/{markId}` and a JSON body with a `reason`.
This query lists the active marks on personal observations, without the reasons:

```sql
SELECT w.slug, m.result_id, m.id AS mark_id, m.kind, m.created_at
FROM result_mark m
JOIN result r ON r.id = m.result_id AND r.workspace_id = m.workspace_id
JOIN review v ON v.id = r.review_id AND v.workspace_id = r.workspace_id
JOIN workspace w ON w.id = m.workspace_id
WHERE v.audience = 'PERSONAL' AND m.removed_at IS NULL
ORDER BY w.slug, m.created_at;
```

The stop keeps every server on the same access rule when the web app starts again.
This change needs no database migration.
