---
"hephaestus": patch
---

The mentor now prepares and settles a project team's review work only while the team may have it: the team still exists, the workspace has the team mentor on, and its team AI rule allows a model to read team work. No member's own AI choice decides this. After the review is sealed for the team, the team AI rule is checked only when the review has ended, before any model is called. A rule that was off only in between stops nothing. When the rule or the team mentor is off at that point or later, the team's review discussion shows the fixed line, and the review records why. A team that no longer exists gets nothing. This stays off until an operator sets `hephaestus.mentor.review.enabled`, so nothing changes yet.
