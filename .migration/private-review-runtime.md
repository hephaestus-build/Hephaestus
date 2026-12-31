#### 🔴 Stop every role before changing the review queue

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role and verify the database backup before the migration.

Remove `priorityClasses.conversations` and `priorityClasses.reviews` from your chart values.
If you supply your own classes, use `priorityClasses.roles` for the server and runtime and `priorityClasses.backups` for backups.

Let queued and active conversation turns finish before you stop the previous server.
If the previous release used sandbox claims, [remove its sandbox workloads](https://docs.hephaestus.build/admin/upgrade#remove-previous-sandbox-workloads) before migration.
Verify that the writable copies are gone.
After the final backup, [transfer the conversations](https://docs.hephaestus.build/admin/upgrade#transfer-conversations-to-the-runtime) with an isolated engine.
Check both counts before you run the schema migration.

The migration moves pending reviews and their retry times to the new queue.
It adds the workflow selections, review targets, evidence references and model call receipts.
It also changes the order in which the server erases personal data.

While every role stays stopped, [transfer the review history](https://docs.hephaestus.build/admin/upgrade#transfer-review-history-to-object-storage).
Then [convert the stored workflows](https://docs.hephaestus.build/admin/upgrade#convert-stored-workflows).
Keep the backup until you have checked the retained history, pending reviews and workflow conversion report.
To return to the previous release, restore the backup before starting the previous server.

**Monitoring.** Update local dashboards and alert routes in the same window.
Remove checks for sandbox Pods, the sandbox gateway, attempt keys and the job queue.
The chart no longer uses the `agent_job_*`, `agent_sandbox_*`, `agent_review_*` or `sandbox_gateway_*` series.
Remove routes for `HephaestusConversationFirstTokenBudgetBurnFast` and `HephaestusConversationFirstTokenBudgetBurnSlow`.
The old `agent_run_first_token_seconds` histogram measured partial answers.

Use `HephaestusReviewRunStalled` for progress and `HephaestusReviewExecutionIncomplete` for repeated gaps.
Route `HephaestusRuntimeDown` and `HephaestusRuntimeRestarting` if you collect kube-state-metrics.
Check the labels and thresholds in [Alert rules](https://docs.hephaestus.build/admin/alert-rules).
