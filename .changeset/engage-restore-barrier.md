---
"hephaestus": minor
---

After a database restore, the recovery profile raises the restore barrier and turns on silent mode.
Hephaestus checks GitHub, GitLab and Slack for earlier writes before it sends again.
Silent mode withholds most of the sends that the barrier releases, and the restore guide says how to follow them up.
On **Instance settings**, review **Sends held after a restore** before you turn off silent mode.
The recovery manifest must give `restorePoint` as an ISO 8601 time in a string, to the microsecond at most.
