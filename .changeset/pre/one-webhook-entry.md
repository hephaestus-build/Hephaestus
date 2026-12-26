---
"hephaestus": patch
---

Refused GitLab and Outline webhook deliveries now count in `webhook.rejected` with the reason `unverified`, as those of GitHub and Slack do. The alert `HephaestusWebhookSignatureRefused` now also covers GitLab and Outline, and its runbook row says what to check. It leaves out the GitLab webhooks of an earlier version, which Hephaestus replaces after the update: they count with the reason `earlier-version`. The webhook addresses stay the same.
