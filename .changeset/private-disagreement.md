---
"hephaestus": minor
---

As a workspace admin or owner, you no longer see a person's disagreement, its date or their reason in Practice reviews. You can still mark a result as incorrect and give your own reason.

Reload open Practice reviews tabs after the update. If you use the API, stop reading `disagreements` on review results and `disagreedAt` on problems. Remove the `disagreed` filter from requests for either list.

**Operators:** Update scripts before the upgrade. Schedule a short stop outside peak hours. Stop the server and web app, upgrade both, then restart them.
