---
"hephaestus": minor
---

A connection to GitHub, GitLab, Slack or Outline is now active or disconnected. It exists only after the tool confirmed it, so a setup that you did not finish no longer shows as "Finishing setup". The API no longer returns `PENDING` as the state or the health of a connection. The upgrade removes the setups that nobody finished. Start such a connection again.

**Operators:** Stop every role before this upgrade. The migration guide has the steps.
