---
"hephaestus": patch
---

After an admin disconnects or suspends a GitHub connection, only a person can connect it again. A server restart or a repeated installation event no longer activates a suspended connection, links a disconnected workspace to its GitHub organization again, or ends the current connection of the workspace. If GitHub suspends a disconnected installation, the workspace no longer pauses. If GitHub renames the account of a disconnected or suspended installation, the workspace keeps its account name. One installation that Hephaestus cannot connect no longer stops the check of the other installations at the server start.
