---
"hephaestus": patch
---

A server with a private repository for product feedback puts less load on its database.
After each save of these settings and every 15 minutes, Hephaestus looks for workspaces that monitor this repository. Before, this search made one database read for each workspace on the server. Now the search makes one read. Hephaestus still checks each workspace that it finds before it removes the repository there.
