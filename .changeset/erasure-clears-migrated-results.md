---
"hephaestus": patch
---

A person's erasure also clears the text of migrated history, the results that the upgrade to 1.0 brought from 0.x, in the workspaces where the person was active. It removes the feedback of migrated history there, with its copies. A cleared result keeps its practice, item, developer, outcome, severity and dates, and its summary reads "Erased text". The erasure report lists a removed piece's comments on the work for an administrator to delete, as it does for other removed feedback.

A copy of migrated feedback that Hephaestus started to post and that never confirmed pauses the erasure of each person who was active in its workspace. The erasure is still admitted: it keeps its hold and waits for an administrator with the failure code `EXTERNAL_COPIES_REQUIRE_REMOVAL`. This holds for an erasure that an administrator starts, for a person who deletes their own account, and for an erasure that recovery replays after a restore, which does not stop the server from starting. The person who deleted their account sees only that an administrator finishes the deletion. The preview and the request page list the copy with its feedback, and the server log names its review and workspace. An administrator of that workspace opens the feedback and selects **Check delivery**, then resumes the erasure. To find such copies before an erasure, run this read-only query:

```sql
SELECT c.workspace_id, f.review_id, c.feedback_id, c.id AS copy_id, c.state, c.write_started_at
FROM feedback_copy c
JOIN feedback f ON f.id = c.feedback_id AND f.workspace_id = c.workspace_id
JOIN review v ON v.id = f.review_id AND v.workspace_id = f.workspace_id
WHERE jsonb_exists(v.checks, 'MIGRATION')
  AND c.posted_at IS NULL
  AND (c.write_started_at IS NOT NULL OR c.state = 'WRITE_STARTED')
  AND NOT (c.state IN ('FAILED', 'WITHHELD') AND c.readback IS NOT DISTINCT FROM 'ABSENT')
  AND NOT (c.kind = 'CHAT_TURN' AND c.last_error IS NOT NULL)
ORDER BY c.workspace_id, c.feedback_id;
```

[A feedback copy has an unresolved provider write](https://docs.hephaestus.build/admin/person-data-requests#a-feedback-copy-has-an-unresolved-provider-write) gives the steps.

The result sheet of a cleared result says that its evidence was withheld, not that nothing was quoted. A result whose citations do not all name their source kind shows no evidence, and a problem shows only the citations that name one.
