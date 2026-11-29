---
"hephaestus": patch
---

No change for people yet: nothing creates team reviews. A new optional setting, `hephaestus.practice-review.team-ai.proof-workspace-ids`, lists the workspaces whose team work may reach an AI model, for a proof with synthetic data only. It is empty by default, and the server warns at startup while it is set. The checks that read it at each model call follow before anything creates team work.
