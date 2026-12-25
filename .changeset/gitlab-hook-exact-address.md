---
"hephaestus": patch
---

Hephaestus now checks the complete address of a GitLab group webhook from a 1.0 release candidate before it records the webhook as its own. It no longer deletes such a webhook if the address is different, for example because an operator changed it. It registers a new webhook and lists the old one for an instance admin to check. If the address contains a key that this server does not know, Hephaestus changes nothing, as before.
