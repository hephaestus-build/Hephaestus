#### 🔴 Stop every role before you remove repository reviews

- **When:** before the window, in the window
- **Action:** Save any repository reports that you need. Download the current version of each repository or file practice that you want to keep. Follow the [upgrade procedure for repository reviews](https://docs.hephaestus.build/admin/upgrade-notes/refactor-remove-repository-review).

The upgrade deletes repository reviews and their schedules. It also deletes trials and saved cases for whole repositories in Calibration.
The upgrade deletes all versions of repository and file practices. It removes the `scan` declaration from the other practice versions.
The previous release cannot run against the new schema.

| Where | Before | After |
| --- | --- | --- |
| Server environment | `PRACTICE_REVIEW_PRACTICE_MODEL_CALLS` | Remove the variable. |
