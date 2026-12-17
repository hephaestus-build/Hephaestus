---
---

No one notices this change in a release. A mentor review request that the model provider refuses with a final client error now ends with `PROVIDER_REFUSED`, and `mentor_review_call_refused_total` counts it as `provider_refused`. No release used the earlier name, and the release note of the mentor review call already names the new one.
