---
"hephaestus": minor
---

The chart contains `files/restore-close-public-pages.sql`. During a restore, it turns off the Statistics page before a server starts. On the database of an earlier release, it also closes the public activity pages. It also changes each stored choice of a person to show public activity into a choice to hide. [Back up and restore](https://docs.hephaestus.build/admin/backup-restore) says when to run it, and how to open the Statistics page again. The upgrade needs no action.
