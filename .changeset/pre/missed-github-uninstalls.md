---
"hephaestus": patch
---

Hephaestus now checks each day whether GitHub still has the App installations that its workspaces use. The check needs the App ID on the connection. The server start adds a missing App ID for each installation that GitHub lists. If someone uninstalled the App and the message of GitHub never arrived, the workspace now closes instead of looking active. Operators get the new `HephaestusGitHubUninstallCheckIncomplete` alert when the daily check cannot finish.
