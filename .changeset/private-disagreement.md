---
"hephaestus": minor
---

As a workspace admin or owner, you no longer see whether or why someone disagreed with feedback. You can still mark a result as incorrect and give your own reason.

Reload open Practice reviews tabs after the update. If you use the API, stop reading `disagreements` on review results and `disagreedAt` on problems. Remove the `disagreed` filter from requests for either list.

**Operators:** Update scripts before the upgrade. Pause staff access to Practice reviews during a short off-peak rollout. Resume access when every server and web app instance runs the new release.
