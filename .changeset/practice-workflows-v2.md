---
"hephaestus": minor
---

A practice workflow can now review several practices and several people at once. In a shared thread, each person whose work the practice is about gets their own result.
Results are saved as soon as their practice is done, and a review that was interrupted goes on without asking the model again for answers that it has.
A review shows the calls that its workflows made and what they read.
Before, a workflow gave one result for one person, and results waited for the end of the review.

**Operators:** Stop every role before this upgrade, because a server of the previous release cannot write reviews after the migration. The migration ends the reviews that are still open and clears the call details of earlier reviews. Finished results and feedback stay.
A custom workflow in the format of an earlier release candidate is removed, and its practice then uses the default workflow. Export such a workflow before the upgrade if you want to write it again.
A practice no longer has a share of tokens in a review, so remove `PRACTICE_REVIEW_PRACTICE_INPUT_TOKENS`: Hephaestus no longer reads it. `PRACTICE_REVIEW_PRACTICE_MODEL_CALLS` now limits only the practices of a scan and the composition of feedback. The budget of the workspace still limits the cost of every review.
