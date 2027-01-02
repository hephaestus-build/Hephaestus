---
"hephaestus": minor
---

Fix the cause before you replay a failed webhook event. Do not replay a GitLab event without valid proof of its webhook registration. It fails again. See [GitLab events from an earlier version](https://docs.hephaestus.build/admin/webhook-replay#gitlab-events-from-an-earlier-version).
