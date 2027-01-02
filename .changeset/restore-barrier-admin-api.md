---
"hephaestus": minor
---

Instance admins can read the restore barrier with `GET /admin/restore-barrier`: whether it holds sends, and how many held sends of each organization have which result.
If a provider cannot answer a check, an instance admin who signed in recently can call `POST /admin/restore-barrier/stop-checks` with the barrier's `heldSince`. It ends the waiting checks of that barrier, so the barrier can lift.
The stop is final: Hephaestus does not send what these checks held, and each stopped send stays listed as unproven. A new send can come only from its source.
