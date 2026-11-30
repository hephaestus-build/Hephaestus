---
"hephaestus": minor
---

Scans now show a team scan's status, timing and progress, and neither what it found nor who asked for it: its row and its page show the repository as Team work, show no counts, and say "Only the team sees what this review found". Its report, files, problems and SARIF export answer as for an unknown scan, and it offers no cancel, nor does a review batch that holds a team review. No team scan exists yet, so nothing changes for workspace admins today.

**API clients:** a scan in `GET /practices/scans`, `GET /practices/scans/{scanId}`, `PATCH /practices/scans/{scanId}/status` and `POST /practices/scans` carries `contentState`, an open enum: a scan reads `SHOWN` or `HIDDEN`. Its `counts` is absent unless `contentState` is `SHOWN`, and a client treats a value it does not know as `HIDDEN`.
