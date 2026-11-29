---
"hephaestus": minor
---

Practice reviews now show a team review's status, timing, cost and coverage, and none of what it found: its row and its page say "Only the team sees what this review found", name the work by its kind only, and offer no cancel. A review of submitted work that was withdrawn, expired or removed says "Evidence no longer available" and shows no observations. The overview, timing and queue leave out a team review's observations and feedback, and filtering the list by practice never finds a team review. No team review exists yet, so nothing changes for workspace admins today.

**API clients:** a review in `GET /practices/reviews`, `GET /practices/reviews/{reviewId}` and the answer of `POST /practices/reviews/{reviewId}/cancel` carries `contentState` (`SHOWN`, `HIDDEN` or `UNAVAILABLE`). Its `results` is `null` unless `contentState` is `SHOWN`, and its `practices` is empty. A client that reads `results` checks `contentState` first.
