---
"hephaestus": patch
---

If a provider refuses the token or key of a connection, Hephaestus now keeps the webhook events that it cannot handle without it. It handles them after an admin replaces the token or key. Before, these events failed after ten attempts, and an admin had to replay each one. Hephaestus deletes an event that still waits after 30 days.

Hephaestus starts no answer from an event that is more than 6 hours old, and no review except of a Slack thread. The fixed reply about self-harm is the exception: Hephaestus sends it also after a longer wait. A Slack direct message that was edited while it waited gets one answer, to its newest text.
