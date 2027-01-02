---
"hephaestus": minor
---

You can replace the GitHub webhook secret without losing deliveries, and the Slack signing secret with a shorter gap. During a rotation, set the old value in the new optional `GITHUB_WEBHOOK_SECRET_PREVIOUS` or `SLACK_SIGNING_SECRET_PREVIOUS`, with an end time at most 14 days ahead in the variable with the suffix `_UNTIL`. The receiver accepts both values until that time, and refuses the old one after it without a restart. `hephaestus-keys.sh --rotate GITHUB_WEBHOOK_SECRET` does this for GitHub. The new alert `HephaestusWebhookSignatureRefused` reports deliveries whose signature no secret matches.
