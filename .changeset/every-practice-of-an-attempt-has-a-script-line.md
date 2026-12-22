---
"hephaestus": patch
---

When the last sandbox of a review stops before it writes its report, an admin now sees a script line for each practice that the sandbox received.
Before, the review showed no script line for these practices, and did not say that something was missing.
The line says that the review has no record of how the script ended. It replaces "did not finish".
The metric `agent.review.practice_scripts` counts these practices with the status `not_finished`, so that share can grow after the upgrade.
