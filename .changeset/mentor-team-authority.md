---
"hephaestus": patch
---

The mentor now prepares and settles a project team's review work only while the team may have it: the team still exists, the workspace has the team mentor on, and its team AI rule allows a model to read team work. No member's own AI choice decides this. After the review is sealed for the team, the team AI rule is checked only when the review has ended, before any model is called. A rule that was off only in between stops nothing. When the rule or the team mentor is off at that point, or goes off before the mentor's message is posted, the team's review discussion shows the fixed line, and the review records why. A team that was removed before the mentor takes up the review gets nothing. If the team is removed after that but before the message is posted, its discussion can show the fixed line. This stays off until an operator sets `hephaestus.mentor.review.enabled`, so nothing changes yet.
