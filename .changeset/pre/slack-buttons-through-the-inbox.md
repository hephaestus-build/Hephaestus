---
"hephaestus": patch
---

A press of a button in Slack now arrives in the same way as every other webhook. Slack still gets its answer only after Hephaestus stored the choice of the person. A person can still withdraw their messages while the workspace is paused. The request URL in the Slack app does not change.

The metric `webhook.rejected` now also counts a press whose signature the server refuses, so the alert `HephaestusWebhookSignatureRefused` can fire for it.
