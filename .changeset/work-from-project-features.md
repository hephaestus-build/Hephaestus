---
"hephaestus": patch
---

GitLab feature access levels decide who can open issues, merge requests and files.
The server checks each feature separately, including when you ask the mentor about your work.
After the upgrade, the first sync reads the project settings.
If a later request fails, the last settings expire at the usual time (48 hours by default).
GitHub review comments appear after the reviewer submits the review.

After an upgrade, Activity and conversations can omit older GitHub review comments until backfill finishes.
If you set `SYNC_BACKFILL_ENABLED=false`, select **Run backfill** for each GitHub connection.
For a disconnected GitHub connection, reconnect it first.
