---
"hephaestus": patch
---

When a workspace deletion fails after the integrations are disconnected, or the server stops, Hephaestus now finishes the deletion by itself and tells the owner so. Before, the workspace stayed active without its integrations until the owner deleted it again. While the deletion runs, an owner of a closed workspace can no longer select **Keep workspace**. After a database restore, the erasure recovery also asks again for a deletion that had not ended. The alert `HephaestusClosedWorkspaceErasureOverdue` also reports a deletion that does not end in two days.
