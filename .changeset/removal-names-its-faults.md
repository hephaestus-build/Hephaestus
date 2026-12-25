---
"hephaestus": patch
---

An error inside Hephaestus while it removes a webhook, an app installation or a bot token no longer looks like a provider that did not answer. If nothing was sent to the provider, Hephaestus tries the removal again, and no admin has to confirm it. The new alert `HephaestusProviderResourceCleanupFailing` reports an error that repeats. A removal whose token GitLab or Outline refuses now waits for authorization, and it continues as soon as the connection gets a new token.
