---
"hephaestus": patch
---

A sign-in with GitHub or GitLab now gets a stored account only if the provider account is at most 5 minutes newer than the stored identity. This applies to first and later sign-ins, and when a person connects an account. If the provider states no creation date, a stored account goes only to the person who signed in to it before. If the check fails, Hephaestus changes nothing in the stored account, and tells the person to write to the privacy contact of the instance.

If you rebuilt GitLab at the same address, Hephaestus can already store the user ID of a newer provider account. That person cannot sign in there: follow **After you rebuild a provider** in the admin guide.

The server also no longer keeps provider tokens in memory after a sign-in.
