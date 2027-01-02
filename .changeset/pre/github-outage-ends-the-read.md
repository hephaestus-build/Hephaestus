---
"hephaestus": patch
---

When GitHub does not answer, Hephaestus now asks at most three times for the same page. Then it ends this read, and the next sync goes on.
Before, one page could cause many more calls while GitHub was down.
The metric `github_sync_errors_total` counts such a read in the new category `unavailable`. Before, it was in `retryable`.
