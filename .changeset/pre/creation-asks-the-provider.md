---
"hephaestus": patch
---

When you create a workspace over the API, the provider of the request decides which choices it has. A provider that cannot start a workspace, or a complete choice of projects that the provider does not have, still gives a 400. The rules on who may create a workspace now answer first. The reason is now in `detail`, with the name of the provider, and no longer in `errors`. The API description no longer lists the values that `kind` can have here.
