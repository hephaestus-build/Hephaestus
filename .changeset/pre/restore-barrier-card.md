---
"hephaestus": minor
---

After a restore, instance admins see the held sends on **Instance settings**, under **Sends held after a restore**. The card shows when the hold started and ended, and what the check of each send found.
If GitHub, GitLab or Slack cannot answer, an instance admin who signed in recently can select **Stop the checks…** there. After the hold ends, **Hold sends again…** starts a new hold for sends still on their way across all workspaces. Stopped sends stay stopped.
`GET /admin/restore-barrier` returns the times as strings with microseconds. Send `heldSince` unchanged to `POST /admin/restore-barrier/stop-checks`. For `POST /admin/restore-barrier/hold`, send both `heldSince` and `liftedAt` unchanged.
