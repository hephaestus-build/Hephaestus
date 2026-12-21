---
"hephaestus": patch
---

The database refuses a pending connection request for a provider without an OAuth sign-in. Only GitHub and Slack have one. The upgrade adds the check itself, and a request that a person started before the upgrade continues.
