---
"hephaestus": minor
---

**API clients:** `POST /api/oauth/callback/{kind}` is removed. GitHub and Slack send the browser back with `GET /api/oauth/callback/{kind}`, which does not change. The callback addresses in your GitHub App and Slack app stay valid.
