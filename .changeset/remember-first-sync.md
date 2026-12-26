---
"hephaestus": patch
---

If the server stops after you connect GitHub, GitLab or Outline and before the first sync starts, it now remembers to start that sync.

Before you upgrade, stop the servers and back up the database. The upgrade converts pending sync requests. To go back to the earlier version, restore the backup.
