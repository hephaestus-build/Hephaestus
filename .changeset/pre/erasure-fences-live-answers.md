---
"hephaestus": minor
---

When a person's data, a Slack channel or another source is erased, or what a workspace's conversations may read narrows, an answer that Hephaestus is still writing in that workspace disappears from every open page right away. Before, the last partial answer stayed on screen and in a page that reconnected until the turn ended. A person erasure now affects only the workspaces where that person's data is. A conversation in another workspace finishes and keeps its answer.

**Operators:** stop every server before you start this release. An older server does not hold the new erasure lock, so a server of each version must not run side by side.
