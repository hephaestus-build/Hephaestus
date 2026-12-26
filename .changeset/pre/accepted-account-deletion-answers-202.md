---
"hephaestus": minor
---

When a person deletes their account and an instance admin must finish it, `DELETE /api/user` now answers with the status 202. Before, it answered 409, although the deletion was accepted. The problem type `account-erasure-accepted` no longer exists.
