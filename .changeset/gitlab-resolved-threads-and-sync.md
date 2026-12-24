---
"hephaestus": patch
---

The database no longer stops a GitLab sync or a webhook when both write the person who resolved a discussion in the same merge request.
Before, Hephaestus sometimes had to do that work again.
