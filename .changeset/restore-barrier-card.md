---
"hephaestus": minor
---

After a restore, instance admins see the held sends on **Instance settings**, under **Sends held after a restore**. The card shows when the hold started and ended, and what the check of each send found.
If GitHub, GitLab or Slack cannot answer, an instance admin who signed in recently can select **Stop the checks…** there. The card asks first, because the stop is final.
`GET /admin/restore-barrier` now returns `heldSince` as a string with microseconds. Send it to `POST /admin/restore-barrier/stop-checks` exactly as you read it.
