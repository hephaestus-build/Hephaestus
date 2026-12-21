---
"hephaestus": minor
---

After a database restore, the recovery profile raises the restore barrier and turns on silent mode.
Hephaestus checks GitHub, GitLab and Slack for earlier writes before it sends again.
On **Instance settings**, review the held sends before you turn off silent mode.
