---
"hephaestus": patch
---

Removing a workspace now also deletes its pending OAuth requests, connection and sync history, Slack channel consent history, work items and their events, feedback copy counters, MCP client grants and pending or completed actions. Disconnecting an integration keeps its history. The change applies to removals after the upgrade.
