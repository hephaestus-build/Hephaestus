---
"hephaestus": patch
---

Outline sync, webhook work and collection changes now stop when the workspace's Outline connection or key changes while they run. Before, work that started with an earlier connection could still change the mirrored documents. If a workspace has two Outline connections that are not disconnected, Outline stays unavailable there until an administrator disconnects one of them. As before, that disconnect also removes the mirrored documents and the selected collections of the other connection. Select its collections again after it.
