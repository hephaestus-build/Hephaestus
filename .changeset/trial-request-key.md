---
"hephaestus": minor
---

Test a Workflow draft on one item or on saved test cases. You can compare two versions before you put one in use.
The Tests tab shows the estimated cost before you start. Tests send no feedback.

In an AI client, use `plan_workflow_tests` and then `run_workflow_tests`.
Over HTTP, use `POST /calibration/tests/plan` and `POST /calibration/tests` in the workspace.
Send a new UUID in `requestKey` for each new request. Reuse it only to repeat the same request.
