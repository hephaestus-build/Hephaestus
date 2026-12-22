---
"hephaestus": minor
---

The settings of the provider connections now have the names that the providers use, with the provider first: for example, `GITHUB_WEBHOOK_SECRET`, `GITHUB_APP_PRIVATE_KEY` and `SLACK_SIGNING_SECRET`. The server does not start if a value is only under an old name, and it names the new one.

**Operators:** Before you upgrade, run `sh hephaestus-keys.sh --rename-keys` of the target release. It copies the keys of the release Secret to their new names and keeps the old ones, so you can go back. Rename the settings that you set outside the chart.
