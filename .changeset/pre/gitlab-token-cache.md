---
"hephaestus": patch
---

You can remove `GITLAB_TOKEN_CACHE_DURATION` from your environment. GitLab workspace setup and token renewal already make their own checks. Neither used the cache that this setting controlled.
