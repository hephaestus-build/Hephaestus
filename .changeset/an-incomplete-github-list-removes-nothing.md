---
"hephaestus": patch
---

A list from GitHub with a hidden entry, a refused page, or a missing part no longer removes stored items.
The same rule now applies to labels, milestones, issue types, teams, collaborators, organization members, sub-issues, and issue dependencies.
It removes an item only after GitHub listed all of them.
In the record `integration.deletion_sweep.skipped`, the `reason` for an incomplete GitHub list is now `NOT_VISIBLE`, `RATE_LIMITED`, `FAILED`, `UNREADABLE`, `HIDDEN_ENTRY`, or `CANCELLED`.
