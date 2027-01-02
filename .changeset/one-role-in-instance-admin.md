---
"hephaestus": minor
---

The **Release** and **Configuration** pages no longer list server roles, because an instance has one role. The API fields `roles` of `GET /api/admin/release` and `GET /api/admin/configuration-readiness`, and the values `RECOMMENDED` and `NOT_APPLICABLE` of a configuration check, are gone. The same field is gone from `release` in `/actuator/info`. If the update check is off, the **Release** page names the Helm value `config.releaseCheckEnabled`. The server refuses a browser measurement report that is larger than 8 KiB.

The check for a sign-in provider now covers each active organization. Before, it covered only the organization of the instance admin.
