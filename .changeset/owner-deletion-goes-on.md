---
"hephaestus": patch
---

When a workspace deletion fails after the integrations are disconnected, or the server stops, Hephaestus now finishes the deletion by itself. Before, the workspace stayed active without its integrations until the owner deleted it again. The alert `HephaestusClosedWorkspaceErasureOverdue` also reports a deletion that does not end in two days.
