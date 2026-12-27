---
"hephaestus": patch
---

If a webhook of a pull request is lost, the next sync now records what happened: new commits, ready for review, a close or a merge on GitHub, and a close without a merge on GitLab.
A practice that reviews on that event then reviews the pull request, if the event is not older than 6 hours.
A webhook that arrives later adds no second event and no second review.
