---
"hephaestus": minor
---

After a database restore, Hephaestus keeps delivery, reviews and model calls on hold until an instance admin releases them.
Reviews that ran at the recovery point end and keep their results.
On **Instance administration → Settings**, check **Sends held after a restore**.
Review the results and the waiting work before you select **Release the hold…**.
Stopping checks does not release the hold.
The audit log shows when recovery started and who released the hold.

Account security emails show when the change occurred and no longer expire after one day.
The recovery page counts waiting security emails and other emails that expired during the hold.
Never release the hold on a clone. Keep outgoing traffic blocked.

The recovery manifest must give `restorePoint` as an ISO 8601 time in a string, to the microsecond at most.

**Operators:** Remove calls to the Silent mode and Emergency stop settings from your deployment scripts.
Before you connect a new installation, check the permissions for reviews and conversations in each organization.
To stop a running server during an incident, set `server.stopped: true` in the Helm values and upgrade the release.
