---
"hephaestus": minor
---

If someone suspends the GitHub App, only the work with GitHub waits now. Before, the whole workspace stopped. Hephaestus still answers questions and reads Slack channels and Outline documents.

Reviews and feedback on work on GitHub wait for the end of the suspension. Hephaestus then starts a sync, continues the reviews and posts the feedback that waited, each comment at most once. It does not post feedback that no longer applies, or whose deadline passed while no server ran. A suspension by an admin still stops the whole workspace.

**Operators:** stop every role for this upgrade. The migration makes each workspace active that only GitHub suspended. See the migration guide.
