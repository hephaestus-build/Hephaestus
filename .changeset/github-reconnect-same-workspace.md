---
"hephaestus": patch
---

A workspace admin who disconnected GitHub can connect a new installation of the same GitHub account to the same workspace, also when GitHub's own notice of it arrives first. Before, that notice could create a second workspace, and the admin saw an error. After a disconnect on this release, the installation now waits until an admin of the workspace connects it or an instance admin adopts it. An earlier disconnect left no record of the GitHub account, so its notice can still create a second workspace. Connecting GitHub again now also starts the sync at once, without a wait for the next server start.
