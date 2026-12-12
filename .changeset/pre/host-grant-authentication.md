---
"hephaestus": patch
---

The editor host API is in place for a paired editor, such as a Figma plugin: it accepts the editor's team grant only, refuses a request that carries a Hephaestus session, and checks the grant, the account and its team membership at every call. A paired editor can disconnect itself. Pairing an editor comes in a later release, so nothing changes for anyone yet.
