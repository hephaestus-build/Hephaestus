---
"hephaestus": minor
---

Operators can see when an AI provider outage kept the mentor from giving feedback. A mentor request now ends with `PROVIDER_UNAVAILABLE` if its last call could not connect, stalled or received HTTP 408, 429 or 5xx. A local deadline alone does not count. Before, it ended with `ATTEMPTS_EXHAUSTED`, which did not name the cause. `mentor_request_provider_unavailable_total` counts these requests, and the new alert `HephaestusMentorProviderUnavailable` warns about them. The number of tries stays the same.
