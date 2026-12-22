---
"hephaestus": minor
---

More operations now have a request limit: those that need no sign-in, call a connected provider or an AI provider, start reviews or other background work, or build a file. A request above a limit gets status 429 and says when to try again. `auth_ratelimit_blocked_total` counts each refused request by `bucket`. A review that a person requests from the team page now counts toward the same limit as every other review request, and a question about team work counts toward the limit for questions to Hephaestus.

These optional settings change the new limits:

- `HEPHAESTUS_RATE_LIMIT_OPEN_REQUEST_CAPACITY` and `HEPHAESTUS_RATE_LIMIT_OPEN_REQUEST_PERIOD`: requests that need no sign-in, from one account or one address, 1200 a minute. The start of a sign-in and the return from the provider count too.
- `HEPHAESTUS_RATE_LIMIT_PROVIDER_CALL_CAPACITY` and `HEPHAESTUS_RATE_LIMIT_PROVIDER_CALL_PERIOD`: requests of one account that ask a connected provider, 300 in 10 minutes.
- `HEPHAESTUS_RATE_LIMIT_MODEL_CHECK_CAPACITY` and `HEPHAESTUS_RATE_LIMIT_MODEL_CHECK_PERIOD`: changes and checks of an AI model by one account, 120 in 10 minutes.
- `HEPHAESTUS_RATE_LIMIT_START_WORK_CAPACITY` and `HEPHAESTUS_RATE_LIMIT_START_WORK_PERIOD`: reviews of past work, scans and other background work that one account starts, 60 in 10 minutes.
- `HEPHAESTUS_RATE_LIMIT_FILE_EXPORT_CAPACITY` and `HEPHAESTUS_RATE_LIMIT_FILE_EXPORT_PERIOD`: files that one account exports, 30 in 10 minutes.
