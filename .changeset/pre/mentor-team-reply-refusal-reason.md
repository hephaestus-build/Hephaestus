---
"hephaestus": patch
---

When the team mentor's check refuses both replies and the team post stays silent, operators can now see why. The server logs one `mentor.review.team_reply_refused` warning with the reason of each refused reply, and the new counter `mentor_review_team_reply_refused_total` counts refused replies by reason. Neither holds the text of a reply. The new alert `HephaestusMentorTeamPostsSilent` (warning) fires when two team posts in one hour stay silent this way. A team post on a result that the review could not determine now says what the review could not settle and what the team can add, and it never says that the work met or missed that practice.
