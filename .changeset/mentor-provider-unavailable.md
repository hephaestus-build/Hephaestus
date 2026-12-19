---
"hephaestus": minor
---

Operators can see when an AI provider outage kept the mentor from giving feedback. A mentor request whose last try failed because the provider did not answer, answered with a server error or limited the rate now ends with `PROVIDER_UNAVAILABLE`. Before, it ended with `ATTEMPTS_EXHAUSTED`, which did not name the cause. `mentor_request_provider_unavailable_total` counts these requests, and the new alert `HephaestusMentorProviderUnavailable` warns about them. The number of tries stays the same.
