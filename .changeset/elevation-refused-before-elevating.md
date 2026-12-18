---
"hephaestus": patch
---

An instance admin who is not a member of a workspace now gets the same "not found" answer as any other non-member on pages that only members can open, such as conversations with Hephaestus, team reviews and team projects. Before, these pages answered "forbidden", could ask for a passkey, and recorded an elevated access for a request that read nothing. Workspace administration still opens with elevated access, and that access is still audited.

No operator action is needed.
