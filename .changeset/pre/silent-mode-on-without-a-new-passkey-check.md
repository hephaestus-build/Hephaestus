---
"hephaestus": patch
---

An instance admin whose account needs a passkey can turn silent mode on with a passkey verification from the last 6 hours (`config.auth.passkeys.adminMaxAge`), so the emergency brake does not wait. Turning silent mode off still needs a verification from the last 5 minutes.
