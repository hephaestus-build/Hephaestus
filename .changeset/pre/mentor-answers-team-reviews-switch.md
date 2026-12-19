---
"hephaestus": minor
---

Operators can turn on the mentor's feedback for project teams with the chart value `config.mentorReviewEnabled`. It is off by default, so an upgrade changes nothing. With it on, the mentor answers the reviews of project teams in each workspace that has the team mentor on. Reviews of individual work stay as they are. While it is off, a team's finished review waits for the mentor for at most two hours and then gets no feedback from it, so turn it on before the first team submits. Outside the chart, set `HEPHAESTUS_MENTOR_REVIEW_ENABLED=true`.
