---
"hephaestus": patch
---

A first sign-in with GitHub or GitLab takes over the unclaimed account of a synced member only if the provider account is not newer than the stored identity. Otherwise Hephaestus changes nothing, and the person sees a page that sends them to the privacy contact of the instance. The admin guide says what to do after you rebuild a sign-in provider.

The server also no longer keeps provider tokens in memory after a sign-in.
