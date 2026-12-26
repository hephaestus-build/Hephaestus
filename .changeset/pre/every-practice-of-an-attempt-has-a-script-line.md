---
"hephaestus": patch
---

When the last result that a review's sandbox sends has no script report, an admin now sees a script line for each practice that the sandbox received.
Before, the review showed no script line for these practices, and did not say that something was missing.
The line says that the review has no record of how the script ended. It replaces "did not finish".
A sandbox that is lost or cancelled still leaves no script line.
Neither does a review that ends because its model provider stays unavailable before any practice has a result.
The metric `agent.review.practice_scripts` counts these practices with the status `not_finished`, so that share can grow after the upgrade.
