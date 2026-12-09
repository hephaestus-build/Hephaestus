---
"hephaestus": patch
---

The mentor's review call now reaches the model. Before, the model gateway refused every review call of the mentor, so such a review posted no feedback, and its request failed after about 30 minutes with no reason. A call that the gateway refuses for good, such as one over the workspace's spent budget, now ends the request at once with its reason. A provider's refusal of the call, such as for a revoked key, is stored as `PROVIDER_UNAVAILABLE`. `mentor_review_call_refused_total` and the `mentor.review.call_refused` log record count and name each refusal, and the new alert `HephaestusMentorReviewCallsRefused` fires when such refusals repeat. Capacity, a budget that other running calls hold, a timeout, a rate limit or a provider's server error still lets a later attempt call again.
