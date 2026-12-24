---
"hephaestus": patch
---

The list of all workspaces in the instance administration loads faster on a server with many workspaces.
Before, Hephaestus made several database reads for each workspace. Now the number of reads does not grow with the number of workspaces.
