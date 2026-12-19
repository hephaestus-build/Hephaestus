---
"hephaestus": minor
---

Work that gets no written feedback now records only its observations. This covers scans, backfills, and reviews of a file, a repository, a Slack thread or a document. A scan or a backfill no longer starts a feedback run that has nothing to write. A document or a Slack thread that is first reviewed after the upgrade no longer gets private written feedback. A review that recorded its observations before the upgrade keeps its feedback.

**Operators:** This is a stopped upgrade. Stop every role, then start all roles on the new release: an older server cannot read the reasons that this release records. See _Stop every role: work without feedback records only observations_ in the migration guide.
