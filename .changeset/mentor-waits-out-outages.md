---
"hephaestus": patch
---

A model call that could not connect to its provider no longer counts against the monthly AI budget.
The counter `mentor_request_provider_unavailable_total` counts failed provider calls for a board.
The alert `HephaestusMentorProviderUnavailable` warns after three such calls in 45 minutes.
