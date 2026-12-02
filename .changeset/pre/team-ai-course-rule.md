---
"hephaestus": minor
---

A team review can now use AI in a workspace that has the team mentor turned on (`teamMentorEnabled` in the workspace features). It is off by default. With it off, a team review stops before a model reads it, as before. One member's AI choice does not stop a team review, and each person's own AI choice still governs their personal reviews and conversations. When an admin turns the team mentor off, the next step of a running team review stops. A team review that already delivered its feedback keeps its status. The proof setting `hephaestus.practice-review.team-ai.proof-workspace-ids` is gone, and the server ignores it if it is still set.
