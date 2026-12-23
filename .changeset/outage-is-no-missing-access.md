---
"hephaestus": patch
---

When GitHub does not answer or limits the GitHub App while Hephaestus asks for an access token, the sync no longer fails as if the workspace had no GitHub access.
The next sync tries again.
An answer of a provider that breaks off now counts as an outage too, so Hephaestus tries such an event again for up to six hours.
