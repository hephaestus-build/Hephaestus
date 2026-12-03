---
"hephaestus": minor
---

A workspace admin can set the course end through the API. Team work that a project team submits is then kept until 6 months after the course end, and never more than 365 days after its submission. Setting the course end, or moving it earlier, moves the expiry date of stored team work earlier; the request asks for a confirmation first, because this cannot be undone. Without a course end, team work is kept for 365 days, as before. Operators can change the 6 months with the Helm value `config.teamWorkKeepAfterCourseEnd` (`HEPHAESTUS_TEAM_WORK_KEEP_AFTER_COURSE_END`). Each change of the course end is a privacy fact, so erasure recovery sets the course end again after a database restore. Setting or clearing the course end answers 503 while its recovery record is stored. The three operations that read, set and clear the course end are public for operators. The upgrade adds a table and needs no action.
