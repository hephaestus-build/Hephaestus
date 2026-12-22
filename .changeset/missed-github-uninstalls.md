---
"hephaestus": patch
---

Hephaestus now checks each day whether GitHub still has the App installations that its workspaces use. The check needs the App ID on the connection. The server start adds it to an older connection when it connects that installation again. It leaves out an installation that GitHub suspended or that this instance does not allow. If someone uninstalled the App and the message of GitHub never arrived, the workspace now closes instead of looking active. At server start, Hephaestus now reads every installation of the App and not only the first 30, so it can also set up workspaces for the others. Operators get the new `HephaestusGitHubUninstallCheckIncomplete` alert when the daily check cannot finish.
