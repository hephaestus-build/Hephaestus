---
"hephaestus": minor
---

The card of an integration, its page and the alert email now say the same thing about a problem with a connection: what is wrong and what to do. The card and the page also say when Hephaestus found the problem, if it recorded the time. The card links to the page where you replace a token or reconnect Slack. Before, the overview did not show a refused or expiring token or a webhook problem.

A connection with a problem now shows **Degraded** instead of **Healthy**.

When an operator turns Slack or Outline off while a workspace is connected, the card and the page now say so. Before, they offered actions that failed. If the connection also has a problem, they say that it can be repaired after an operator turns the tool on.

**Operators:** If your own program reads `connectionProblem`, `credentialsUnreadableSince` or `webhookFailure` of a connection from the API, update it before the upgrade. The web app needs no change.
