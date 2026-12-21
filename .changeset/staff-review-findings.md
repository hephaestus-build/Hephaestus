---
"hephaestus": minor
---

As a workspace admin or owner, you no longer see personal reviews in **Observations** and **Problems** or their tab counts. This keeps a person's learning history out of workspace administration. You can still see your own observations in your Practice profile.

You can review and mark findings from operational reviews, such as scans. You can read team findings while you belong to the team. Existing marks stay in history.

The review trace also leaves out personal findings and their links to feedback. Personal reviews still show in **Reviews** and in the details of a piece of work, with counts by outcome. Feedback details can still show the observations behind a piece of feedback.

If you use the API, expect shorter lists and a 404 for personal results, problems and marks in Practice reviews. A trace that starts at a personal review, result or problem also returns 404.

**Operators:** Schedule a short stop outside peak hours to upgrade the server and web app together. Ask admins to reload open Practice reviews tabs after the upgrade. No database migration is needed.
