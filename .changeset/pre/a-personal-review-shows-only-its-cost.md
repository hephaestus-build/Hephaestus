---
"hephaestus": minor
---

For a personal review, workspace admins now read what the whole review cost.
They no longer read its calls, tokens, attempts and job details.

In the API, `costUsd`, `priced` and `includesUpperBound` of a review moved from `usage` to the new object `cost`.
`usage` and `runtime` are `null` for a personal review. `jobCount` and `activeJobCount` stay.
