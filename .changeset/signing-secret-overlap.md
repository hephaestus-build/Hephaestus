---
"hephaestus": minor
---

You can replace the GitHub webhook secret without losing deliveries, and the Slack signing secret with a shorter gap. During a rotation, set the old value in the new optional `WEBHOOK_PREVIOUS_SECRET` or `HEPHAESTUS_INTEGRATION_SLACK_PREVIOUS_SIGNING_SECRET`, and the receiver accepts both. `hephaestus-keys.sh --rotate WEBHOOK_SECRET` does this for GitHub. The new alert `HephaestusWebhookSignatureRefused` reports deliveries whose signature no secret matches.
