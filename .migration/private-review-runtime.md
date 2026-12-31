#### 🔴 Stop every role before changing the review queue

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role and verify the database backup before the migration.

Before the window, wait until no Slack reply waits to be sent or removed. The migration stops if one does.

Remove `priorityClasses.conversations` and `priorityClasses.reviews` from your chart values.
If you supply your own classes, use `priorityClasses.roles` for the server and runtime and `priorityClasses.backups` for backups.

If the previous release used sandbox claims, [remove its sandbox workloads](https://docs.hephaestus.build/admin/upgrade#remove-previous-sandbox-workloads) before migration.
Verify that the writable copies are gone.

The migration ends each open review with the reason that the engine changed. Start a new review where you need one.
A model call that was open at the stop closes without a price.
Results, sent feedback and goals stay. Nobody gets feedback again that they already received.
The migration deletes earlier conversations and the step details of earlier reviews. Messages in Slack stay in Slack.
Tell your users before the window: a person who wants to keep a conversation downloads their data before it.
An unchanged copy of a shipped practice moves to the new files of its workflow.
A workflow with changes of its own does not run until an admin publishes it again.
It also changes the order in which the server erases personal data.

Keep the backup until you have checked the results, the practices and a new review.
To return to the previous release, restore the backup before starting the previous server.

**Monitoring.** Update local dashboards and alert routes in the same window.
Remove checks for sandbox Pods, the sandbox gateway, attempt keys and the job queue.
The chart no longer uses the `agent_job_*`, `agent_sandbox_*`, `agent_review_*` or `sandbox_gateway_*` series.
Remove routes for `HephaestusConversationFirstTokenBudgetBurnFast` and `HephaestusConversationFirstTokenBudgetBurnSlow`.
The old `agent_run_first_token_seconds` histogram measured partial answers.

Use `HephaestusReviewRunStalled` for progress and `HephaestusReviewExecutionIncomplete` for repeated gaps.
Route `HephaestusRuntimeDown` and `HephaestusRuntimeRestarting` if you collect kube-state-metrics.
Check the labels and thresholds in [Alert rules](https://docs.hephaestus.build/admin/alert-rules).
