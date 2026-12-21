---
"hephaestus": minor
---

Instance admins can read the restore barrier with `GET /admin/restore-barrier`: whether it holds sends, the outcome of each check, and the held sends.
If a provider cannot answer a check, `POST /admin/restore-barrier/stop-checks` ends the waiting checks, so the barrier can lift.
The stop is final: Hephaestus does not send what these checks held, and each stopped send stays listed as unproven. A new send can come only from its source.
