---
"hephaestus": minor
---

The programs of a review can store each step that they finish.
If a server is lost, the next attempt gets the stored steps back and does not pay for them again, when it goes on with the same copy of the work.
A review uses this only for practices that come from a workflow package.
Hephaestus deletes the contents of the steps 14 days after a review ends (`AGENT_PAYLOAD_RETENTION`).
In a review that stays open, they go when the step is 14 days old and its copy of the work expired.
They go earlier when the review is cancelled, loses its access, or captures the work again.
The erasure of a person deletes the steps of each review whose copy of the work names the person.
The new metric `practice_review_steps_ended_total` counts the steps by kind, status and reason.

**Operators:** Stop every role before this upgrade.
