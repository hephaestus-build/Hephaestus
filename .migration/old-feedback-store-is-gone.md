#### 🔴 Remove the old feedback alerts from your alert routing

- **When:** after the upgrade
- **Action:** Remove the names of the old feedback alerts from your alert routing and your silences. Use the `HephaestusOutbox` alerts.

These alerts are gone, with their metrics and their dashboard panels:

- `HephaestusFeedbackDeliveriesFailing`
- `HephaestusFeedbackDeliverySlow`
- `HephaestusFeedbackDeliveryStalled`
- `HephaestusFeedbackCopyDeadlinePassed`
- `HephaestusFeedbackSendRetrying`
- `HephaestusFeedbackSendMetricsUnavailable`
- `HephaestusFeedbackReadbackUnknown`

The `HephaestusOutbox` alerts report a comment or an answer that fails, waits or has an unknown result.
Such an alert has the `kind` label `INTEGRATION`.
If your routing and your silences name none of the old alerts, do nothing.
