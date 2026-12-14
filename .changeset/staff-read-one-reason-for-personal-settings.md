---
"hephaestus": minor
---

Staff see one reason when feedback was not sent because of a person's settings. The same reason covers other causes, so the **Why withheld** filter has the new group **Reason not shown**. People still see the exact reason on their own pages. A reply to `/hephaestus review` on a pull request or merge request does not name a person's AI choice.

API clients: staff reads return `NOT_SENT_AGAIN` for feedback, `ROLE_UNAVAILABLE` for a practice in a review and `NO_ACTIVE_PRACTICE` for a work event in these cases. A filter by the exact reason finds nothing. The facts of a feedback check no longer have `modelAllowed` and `deliveryEnabled`.
