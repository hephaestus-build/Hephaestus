---
"hephaestus": patch
---

A team post no longer loses its choice because the mentor wrote an option id in the wrong form. The mentor now writes only the text of each option, and Hephaestus numbers the options itself. Operators can see how often the mentor offers no choice where the review could give one, in the new counter `mentor_review_team_choice_declined_total`. The mentor decides that the team has no real choice between strategies there, so this is no failure and no alert fires.
