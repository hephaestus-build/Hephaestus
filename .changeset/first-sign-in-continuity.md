---
"hephaestus": patch
---

A sign-in with GitHub or GitLab gets a stored account only if the provider account is not newer than the stored identity. This applies to first and later sign-ins, and to connected accounts. An unclaimed account also needs a creation date from the provider. If the check fails, Hephaestus changes nothing, and the person sees a page that sends them to the privacy contact of the instance. If you rebuilt GitLab at the same address, people with a newer provider account cannot sign in there: follow **After you rebuild a provider** in the admin guide.

The server also no longer keeps provider tokens in memory after a sign-in.
