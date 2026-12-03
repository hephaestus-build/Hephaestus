---
"hephaestus": patch
---

The upgrade applies one database migration on its own: feedback can now rest only on observations of its own review's team, or on observations of no team when its review has none. So feedback that others read never rests on a team's observation, and a team's feedback never rests on another team's observation. Two reads now ask the database only for rows of the workspace. No operator action is needed.
