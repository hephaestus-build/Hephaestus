---
"hephaestus": minor
---

The chart contains `files/restore-close-public-pages.sql`. During a restore, it turns off the Statistics page before a server starts. It also closes the public activity pages, which only an earlier release serves. [Back up and restore](https://docs.hephaestus.build/admin/backup-restore) says when to run it, and how to open the Statistics page again. The upgrade needs no action.
