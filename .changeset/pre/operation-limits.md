---
"hephaestus": minor
---

More operations now have a request limit: those that need no sign-in, call a connected provider or an AI provider, start reviews or other background work, or build a file. A request above a limit gets status 429 and says when to try again. `auth_ratelimit_blocked_total` counts each refused request by `bucket`. A review that a person requests from the team page now counts toward the same limit as the other review requests from the app and from an editor, and a question about team work counts toward the limit for questions to Hephaestus.

The new limits are fixed, and the chart has no value that changes them:

- Some requests that need no sign-in, such as the list of sign-in providers and the unsubscribe link: 1200 a minute from one account or one address. The start of a sign-in and the return from the provider count too.
- Requests that ask a connected provider: 300 in 10 minutes for each account.
- Changes and checks of an AI model: 120 in 10 minutes for each account.
- Background work, such as scans and estimates for reviews of past work: 60 in 10 minutes for each account. Confirming, pausing, resuming or cancelling a review of past work does not count.
- Exports of files: 30 in 10 minutes for each account.
