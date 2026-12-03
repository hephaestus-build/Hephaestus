---
"hephaestus": patch
---

When a review job finishes or is removed before its cancellation arrives, Hephaestus completes the cancellation request without retrying. Jobs that are still active end with the recorded cancellation reason.
