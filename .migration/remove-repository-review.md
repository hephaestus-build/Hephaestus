#### 🔴 Stop every role before you remove repository reviews

- **When:** before the window, in the window
- **Action:** Save any repository reports that you need. Follow the [upgrade procedure for repository reviews](https://docs.hephaestus.build/admin/upgrade-notes/refactor-remove-repository-review).

The upgrade deletes repository reviews and their schedules. It also deletes trials and saved cases for whole repositories in Calibration.
The previous release cannot run against the new schema.

| Where | Before | After |
| --- | --- | --- |
| Server environment | `PRACTICE_REVIEW_PRACTICE_MODEL_CALLS` | Remove the variable. |
