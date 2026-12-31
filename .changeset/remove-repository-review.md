---
"hephaestus": minor
---

Hephaestus no longer reviews a whole repository. You can still review a batch of work items. A review can still read repository files and history.

The upgrade deletes all versions of practices that review only repositories or files, including those that an administrator wrote. Before deletion, the upgrade logs how many of these practices an administrator wrote, changed after adoption or kept unchanged from the catalog. To keep the current version, open **Practices**, then **More actions** on the practice's row and select **Download as files** before the upgrade. The upgrade permanently removes the `scan` declaration from all other practice versions.

**Operators:** Back up the database and stop every role before the upgrade. The upgrade deletes repository reviews, their results and reports, their schedules and saved repository cases in Calibration. Remove `PRACTICE_REVIEW_PRACTICE_MODEL_CALLS` from the server configuration. Remove the `scan` section from practice files before you import them.
