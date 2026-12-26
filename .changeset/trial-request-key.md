---
"hephaestus": minor
---

If your AI client gets no answer when it tries a practice, it can repeat the request without a second charge.
Send a new UUID as `requestKey` in `try_practice` or as the `Idempotency-Key` header over HTTP for each new trial.
Reuse that UUID only to repeat the same request.
