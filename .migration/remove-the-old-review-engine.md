#### 🔴 Remove the series of the earlier review engine from your dashboards

- **When:** after the upgrade
- **Action:** Remove `conversation_live_streams`, `conversation_live_read_failures_total` and the alert `HephaestusConversationLiveReadsFailing` from your own dashboards and alert routes.

The chart sets `HEPHAESTUS_RUNTIME_URL`. If you start the server without the chart, set it to the address of the workflow runtime.
Without it, the server starts no review and has no conversation routes.

The API of the review queue no longer has `heldForBudget`, the queue state `HELD` or the evidence `QUEUE_HELD_FOR_BUDGET`.
A call pool no longer has `baselineFirstTokenMs`.
Change API clients that read them.
