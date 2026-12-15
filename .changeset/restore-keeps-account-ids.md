---
"hephaestus": patch
---

After a restore, new accounts never reuse an ID that the privacy journal names. Erasure recovery moves the account ID sequence past every account that its manifest names before it replays a fact. If the runtime role cannot move the sequence, the recovery stops with the reason `ACCOUNT_IDS`.
