---
"hephaestus": patch
---

The server decides on the consent of a Slack channel in the transaction that stores a message. A pause or a revocation of the channel waits for that transaction or goes first. For a deleted channel message, the inbox keeps only which message it was.

The webhook answer `503` with the detail `gate-unavailable` no longer occurs. If the database cannot answer, the detail is `store-failed`. A Slack channel message without consent gets `202` with `status: ok` and adds no event. `webhook.publish` counts it with `outcome=success`, as it counts a duplicate.
