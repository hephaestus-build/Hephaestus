---
"hephaestus": minor
---

If the reply to a request for a review of past work is lost, you can retry it without creating a second batch.

**API clients:** Send a new UUID in the `Idempotency-Key` header for each `createReviewBatch` request. Reuse the key and request body for a retry. If the estimate is still in progress, retry after the 409 response. A different request with the same key receives 422.

A browser client on another origin can now send `Idempotency-Key`, also for a repeated scan request.
