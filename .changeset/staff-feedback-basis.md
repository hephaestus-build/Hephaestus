---
"hephaestus": minor
---

As a workspace admin or owner, you no longer see the personal observations behind a piece of feedback. Its details used to show the outcome, severity and summary of each one. **Based on** now lists only observations from operational reviews, such as scans, and from teams you belong to. This keeps a person's learning history out of workspace administration. People still see their own observations in their Practice profile.

You still see the feedback, its delivery status and, for feedback on the work, its text. You can still withdraw and restore it.

When you filter **Feedback** by one practice or group, feedback from personal reviews stays off the list. A note above the list says so.

If you use the API, `basis`, `resultCount` and `unverifiedHistory` of a piece of feedback leave out personal observations. The `practiceSlug` and `groupSlug` filters no longer match feedback from personal reviews.
