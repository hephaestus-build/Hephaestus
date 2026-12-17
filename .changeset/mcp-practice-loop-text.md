---
"hephaestus": minor
---

Your workspace MCP client now sees when each team last submitted, so it can tell which teams submitted recently. The time does not say who submitted. To pick a submitted version of a team's board, `try_practice` now takes `submittedVersionId`, so a client no longer confuses it with the practice version. A saved prompt or script that passes `versionId` to `try_practice` must pass `submittedVersionId` instead. `remove_practice` now says that a finished trial counts as review history and that you stop such a practice instead.
