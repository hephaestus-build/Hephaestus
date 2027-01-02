---
"hephaestus": patch
---

After a restore, instance admins see the held sends of every organization on **Sends held after a restore**.
Each row gives the organization, the kind of send, the result and the number. The card shows no workspace, person or text.

**Stop the checks…** ends the checks of every organization, also of a suspended one.
Before, a check in another organization could keep the hold in place without a sign on the card.

Hephaestus now also checks the held sends of suspended organizations, and ends those that no check can prove.
The alert `HephaestusRestoreBarrierHeld` counts them too.

`GET /admin/restore-barrier` has no `cursor` and `size` parameters. Its `organizations` field replaces `sends`.
