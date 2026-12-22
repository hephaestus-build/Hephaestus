---
"hephaestus": patch
---

Only GitHub and Slack use an OAuth callback to connect a workspace. The database now rejects a pending connection request for any other provider. The upgrade removes such requests and keeps those for GitHub and Slack.
