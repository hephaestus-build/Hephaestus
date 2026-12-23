---
"hephaestus": patch
---

An outage or a rate limit of the AI provider no longer costs a developer the feedback of a review after three tries. Hephaestus tries again about every ten minutes until the time for that feedback ends.

For operators: `mentor_request_provider_unavailable_total` now counts each failed review call at once, not each request that ended. `HephaestusMentorProviderUnavailable` warns after three failed calls in 45 minutes, while the requests still wait. `mentor_review_call_refused_total` no longer has the values `page_no_capacity` and `page_provider_unavailable`.
