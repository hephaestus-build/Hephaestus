---
"hephaestus": minor
---

The settings of the provider connections now have the names that the providers use, with the provider first: for example, `GITHUB_WEBHOOK_SECRET`, `GITHUB_APP_PRIVATE_KEY` and `SLACK_SIGNING_SECRET`. The server does not start if a value is only under an old name, and it names the new one.
