---
"hephaestus": patch
---

When a workspace deletion fails after the integrations are disconnected, or the server stops, Hephaestus now finishes the deletion by itself and tells the owner so. Before, the workspace stayed active without its integrations until the owner deleted it again. While the deletion runs, the workspace is suspended, its settings say that it is being deleted, and nobody can resume or keep it. After a database restore, the erasure recovery also erases a workspace whose deletion had not ended. The alert `HephaestusClosedWorkspaceErasureOverdue` also reports a deletion that does not end in three days.
