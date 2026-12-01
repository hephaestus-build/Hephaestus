---
"hephaestus": patch
---

Hephaestus can now take up a sealed review for its mentor: it checks again that you still consent, that you are still a member, and that the review still belongs to the mentor, then queues the mentor's work, or records why it did not. Work that runs out of time or tries ends without a result. This stays off until an operator sets `hephaestus.mentor.review.enabled`, so nothing changes yet.
