---
"hephaestus": minor
---

As a workspace admin or owner, you no longer see how the observations of a personal review came out. The details of a review used to count them by outcome for each practice. The details of a personal review also do not say why Hephaestus refused an observation. This keeps a person's learning history out of workspace administration. People still see their own observations in their Practice profile.

You still see each personal review with its work, status, times and cost, and which practices it checked. You still see the outcomes of operational reviews, such as scans, and of reviews of teams you belong to.

The **Overview** no longer counts the observations of personal reviews, in total, over time or by practice. Its **Practices** table also leaves out their feedback. If your workspace has only personal reviews, the **Overview** shows no observations and no practice rows. Personal reviews still count in the reviews, the feedback totals and the review times.

The practice and group filters of **Reviews** now also find a review whose only observation of that practice was marked incorrect.

If you use the API, `results` is null for each practice of a personal review, and for the review itself. The trace of a piece of work also returns null `results` for a practice that no review covered. The file coverage of a review leaves out the ID of a personal observation. The overview leaves personal observations out of `results`, `resultsMarkedIncorrect`, `practices` and the `results` of each bucket.
