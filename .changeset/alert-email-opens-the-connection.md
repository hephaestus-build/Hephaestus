---
"hephaestus": patch
---

The email about a problem with a connection now names the tool, the workspace and the problem in its subject, also when the alert closes. Its link opens the page where you can fix the problem. Before, it always opened the workspace settings, which have no control for a token. Hephaestus also checks an alert again before it sends the email. It skips the alert if an admin suspended or disconnected the connection in the meantime, and it skips an alert about a removed Slack app if another Slack team is connected.
