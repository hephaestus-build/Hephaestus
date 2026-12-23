---
"hephaestus": minor
---

The API description of a new workspace says that the token is required, as the server demands it.
A client no longer sends an account type: the server stores the type that the provider reports, and ignores one that an older client sends.
If the token is missing, the answer names the field `accessToken`.
