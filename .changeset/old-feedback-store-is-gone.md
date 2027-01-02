---
"hephaestus": minor
---

A session sends each comment on the work and each answer to a person, and the earlier store of sent feedback is gone. The admin pages, the export of a person and the erasure of a person read the comments from the session.

**Operators:** The alerts `HephaestusFeedbackDeliveriesFailing`, `HephaestusFeedbackDeliverySlow`, `HephaestusFeedbackDeliveryStalled`, `HephaestusFeedbackCopyDeadlinePassed`, `HephaestusFeedbackSendRetrying`, `HephaestusFeedbackSendMetricsUnavailable` and `HephaestusFeedbackReadbackUnknown` are gone, with their metrics and their dashboard panels. The `HephaestusOutbox` alerts report a comment or an answer that fails, waits or has an unknown result, with the `kind` label `INTEGRATION`. If your alert routing or a silence names one of the old alerts, remove the name.
