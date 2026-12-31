---
"hephaestus": minor
---

Practice reviews and conversations now use one private workflow runtime. The chart uses the signed image in `images.runtime` and no longer accepts `images.agent` or `sandbox` settings. The runtime deletes its state of a review 30 days after the capture of the work.

**Operators:** Stop all roles and verify the backup before the migration. The migration ends each open review. It does not move earlier conversations or the step details of earlier reviews to the new runtime. Results, feedback and goals stay. A workflow that you changed does not run until you publish it again. Supply model bindings and separate storage for workflow state and evidence. If you supply priority classes, use `roles` and `backups`. Remove `server.drainTimeoutSeconds` and `server.modelOutageWindowSeconds`.
